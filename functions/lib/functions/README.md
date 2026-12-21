# Java Cloud Functions

Read [AGENTS.md](AGENTS.md) for verification and deployment rules. Verify with
`mvn clean verify`. Deployment requires explicit operator approval. For an
approved single-function deployment, run
`./deployFunctionsToGCloud.sh <dev|prod> <function_name>` from this directory.

Cloud Scheduler jobs are managed separately by scripts in this directory.
Inspect their arguments and the target project before any approved
scheduler change.

## Provision a partner integration

Use Java 17 and Maven. The command previews the target project and settings
without contacting Firebase:

```bash
./provisionPartnerIntegration.sh --environment dev \
  --partner example-club --organiser '<organiser-user-id>' \
  --origin https://partner.example
```

Use the `organiserId` recorded on the club's events. Repeat `--origin` for each
website origin, including `www` separately when needed. Use no trailing slash
or page path. Production origins require HTTPS; development also permits
explicit localhost ports such as `http://localhost:3000`.

To create the record, authenticate with `gcloud auth application-default login`,
then rerun the command with `--apply`. Use `--environment prod` to target
production. The operator needs permission to create Firestore documents in the
selected project. Unset `FIRESTORE_EMULATOR_HOST` for an apply operation.

The command atomically creates `PartnerIntegrations/<integration-id>` and refuses
to overwrite an existing record. Only the key's SHA-256 hash is stored. The
original key is displayed once after creation; save it outside the repository
and give it to the partner with the API reference. Do not tee or log this output.
Use independent keys in development and production.

Inspect the configuration in Firebase Console. Set `enabled` to `false` to
disable the integration. If creation fails or times out, inspect the selected
project before retrying; the record might already exist. Provisioning does not
deploy the backend or change the partner's website.

## Switch Stripe to queued fulfilment

Merge during the maintenance window only. The master workflow deploys the
functions in parallel to development and production.

1. Stop new checkouts at the backend, including partner checkouts. Keep the
   current webhook and cleanup job active while buyers finish. Expire remaining
   open checkouts on the correct connected accounts.
2. Match each completed checkout to one order and each expiry to one release
   of reserved tickets. Resolve failed webhook deliveries, missing orders and
   outstanding Stripe sessions before the merge. Existing pending approvals
   with orders can remain open.
3. Pause cleanup. Record the current function revisions and back up Firestore.
   Check that the webhook and cleanup service accounts can publish to
   `process-fulfilment-sessions-topic`. Verify dead-letter forwarding below.
4. Keep checkout closed until the deployment finishes. Check the scheduler
   state after deployment. Test a paid checkout, a free checkout, a pending
   approval and an expiry. Replay a delivery and check that the order count
   and ticket availability stay the same.
5. Check that each session moves from `FulfilmentSessions` to
   `ArchivedFulfilmentSessions` under the same ID. Match the Stripe total
   against the original ticket subtotal minus the SPORTSHUB promo and Stripe
   coupon plus the buyer surcharge. Check forms and emails. Resume cleanup
   and checkout, then monitor webhook failures and the dead-letter topic.

If a check fails, keep checkout closed. Reconcile all published Stripe
sessions before restoring prior revisions. The prior webhook cannot detect
orders that the queue created by fulfilment session ID.

## Grant dead-letter forwarding

Pub/Sub moves a failing `processFulfilmentSession` message to
`process-fulfilment-sessions-dead-letter` only when its service agent may publish
to that topic and acknowledge on the trigger subscription. CI sets the
dead-letter policy on each deploy but cannot change IAM policy, so a project
Owner grants this once per project, after `processFulfilmentSession` is deployed:

```bash
./setupProcessFulfilmentSessionTopic.sh dev grant-dead-letter-access
./setupProcessFulfilmentSessionTopic.sh prod grant-dead-letter-access
```

Run it again if the function's Eventarc trigger is recreated, because the grant is
on the trigger subscription.

## Replay a dead-lettered fulfilment session

`processFulfilmentSession` retries a failing message 5 times, then Pub/Sub moves
it to `process-fulfilment-sessions-dead-letter`. That topic has no subscriber and
keeps messages for 7 days (`setupProcessFulfilmentSessionTopic.sh`), so a replay
must start within 7 days of the failure. The session document stays in
`FulfilmentSessions` with `isFulfilmentSessionCrystalised: true` until a replay
succeeds. For a Pyng checkout with `status: COMPLETED`, the buyer has paid but has
no tickets.

Fix the cause before replaying, using the processor's error log for the session.
A replay of an unchanged cause fails again and returns to the dead-letter topic.
If the cause cannot be fixed, for example the event was deleted, resolve the
purchase with the buyer and organiser instead of replaying.

Replaying is safe to repeat: the processor skips a session the event already
records. Run these commands from the repository root, which has the gitignored
`.tmp/` directory, with the operator's approval. Set the project
(`socialsports-44162` for dev, `socialsportsprod` for prod), the session id, and a
time before the session started:

```bash
PROJECT=socialsportsprod
SESSION_ID='<fulfilment-session-id>'
SINCE='2026-11-20T00:00:00Z'
```

Create a temporary subscription and seek it back to `SINCE`. Topic retention lets a
new subscription read messages published before it was created:

```bash
gcloud pubsub subscriptions create fulfilment-dead-letter-replay \
  --topic=process-fulfilment-sessions-dead-letter --project="$PROJECT"
gcloud pubsub subscriptions seek fulfilment-dead-letter-replay \
  --time="$SINCE" --project="$PROJECT"
```

Pull without acknowledging, and extract the session's message body. The pulled
data is base64-encoded session JSON. One pull can return fewer messages than are
available, so repeat it until the file is not empty:

```bash
gcloud pubsub subscriptions pull fulfilment-dead-letter-replay \
  --limit=100 --format=json --project="$PROJECT" \
  | jq -r --arg id "$SESSION_ID" \
    '.[].message.data | @base64d | fromjson | select(.id == $id) | tojson' \
  | head -n 1 > .tmp/dead-letter-session.json
```

Check the JSON's `id`, `status`, `eventData.eventId`, and purchaser, then publish
it unchanged to the processing topic and watch the `processFulfilmentSession` logs:

```bash
gcloud pubsub topics publish process-fulfilment-sessions-topic \
  --message="$(cat .tmp/dead-letter-session.json)" --project="$PROJECT"
```

A successful replay moves the session to `ArchivedFulfilmentSessions`. Delete the
temporary subscription afterwards; the topic keeps its messages:

```bash
gcloud pubsub subscriptions delete fulfilment-dead-letter-replay --project="$PROJECT"
```

## AI error alerts

Cloud Logging routes eligible function errors through the `error-log-alerts`
Pub/Sub topic to `explainErrorAlert`. The function writes structured evidence and
an optional AI interpretation to the dedicated `sportshub-alert-sms` log.
Cloud Monitoring extracts `jsonPayload.sms` as `documentation.subject`: a
255 UTF-8 byte complete-sentence trim of the AI interpretation. The log also
stores a longer `aiInterpretation` for Logs Explorer and email body content,
plus a factual `headline`. The link selects the fingerprint's summaries from
the last seven days; each summary includes a link to the original error.
Existing Google Cloud log permissions apply.

The existing Google Monitoring email and SMS channels remain the delivery
mechanism. Email includes the SMS sentences, evidence/AI link, and Quick
Links. SMS uses the extracted 255-byte AI subject. No separate email sender
is needed.

Observed log evidence is primary. The optional AI explanation is prompted to
summarize supported observations, identify missing evidence, and suggest a
specific next investigation check when supported. Hypotheses remain labelled
unconfirmed; prompt instructions do not guarantee that generated claims are true.

- `AlertLogPolicy` filters known noise and prevents summary recursion.
- `CloudLogEntryParser` selects supported message fields and HTTP evidence;
  `ParsedErrorLog` sanitizes evidence before truncation.
- `ErrorAlertFingerprint` and the factual headline use the same normalized
  first line, so changing AI wording cannot change incident identity.
- `ExplainErrorAlertService` coordinates reservations, optional interpretation
  and publication. Facts are published even when AI is unavailable.
- `ErrorAlertDedupRepository` reserves one global slot, fences completion/release
  to the owner, and fails closed on errors. The global cooldown also suppresses
  repeats of any individual error, so per-fingerprint state is unnecessary.
- `CloudLoggingNearbyLogFetcher` reads one newest-first page of at most 100
  entries, selects at most 30, and returns at most 8,000 characters in time order.
  The summarizer retains a final prompt-size guard.

Both the sink filter and runtime policy exclude the exact Firebase
callable GET rejection: `Invalid request, unable to process.`, the
`deployment-callable=true` label, HTTP method `GET`, and source function
`_on_call_handler`. POST errors and entries missing any of those fields remain
eligible. Runtime filtering happens before reserving a notification slot.
Recursion is identified by the dedicated log or explainer service metadata,
not marker text inside application errors.

The runtime uses application-default credentials and explicit `PROJECT_NAME`,
without loading application Firebase credentials or PostHog. Its service
account needs `roles/logging.viewer`, `roles/logging.logWriter`,
`roles/datastore.user`, and `roles/aiplatform.user`.

Each error fingerprint can send at most three texts in seven days. A repeat of that error is acknowledged, including while its own send is in progress. At most three texts across any fingerprints go out in ten minutes, so a burst of distinct errors cannot use the whole day. A rolling 24-hour limit of 20 publications matches Monitoring's
log-alert budget. A reservation counts toward both limits until its text is sent or the send is released. Publication failure releases the
lease and escapes the handler. Completion failure escapes without releasing
early. The deployment enables retries with a two-minute function timeout;
events older than one hour are acknowledged without processing. Firestore and
Logging do not share a transaction, so duplicate publication remains possible.
The publisher uses a deterministic insert ID for source-event redelivery.

### Configuration and rollout

Merges to `master` deploy `explainErrorAlert` and reconcile its existing sink
filter and policy after the application functions finish. Development runs
first; a failed development rollout prevents the production rollout. Development
notifications are always disabled, including when applying a policy manually.
Production preserves its current recipients and enabled/disabled state. The
sink's enabled/disabled state is preserved. When the development sink is disabled,
direct Pub/Sub test events can exercise the function without sending notifications.

CI requires an existing topic, sink and uniquely named AI policy. It never
provisions APIs, grants IAM or discovers notification channels. The deployment
identity needs function deployment,
Logging sink update and Monitoring policy update permissions; its runtime service
account needs the roles above. Complete the initial coordinated rollout and
validate development before merging the CI change.

Preview the configuration without Cloud writes:

```bash
python3 error_alert_config.py filter --environment dev
python3 error_alert_config.py policy --environment dev
```

Use the smallest approved operation:

- Sink filter only: `./updateErrorLogAlertSink.sh <dev|prod>` updates an existing
  sink without touching IAM, topics, APIs, notification policy or recipients.
- Policy only: `python3 error_alert_config.py apply-policy --environment <dev|prod>
  --channel <channel-resource>` fetches current state, rejects ambiguous policy
  names, and updates managed fields while preserving the condition ID.
  Repeat `--channel` for every intended recipient channel. No automatic discovery.
- Initial provisioning: `./setupErrorLogAlertSink.sh <dev|prod> [channel-resource...]`
  validates/renders the policy before enabling APIs,
  granting runtime and sink IAM, creating the topic/sink, and applying the policy.
  Production requires explicit project-scoped channels; omit channels in development.
- Function only: `./deployFunctionsToGCloud.sh <dev|prod> explainErrorAlert`.
- Routine coordinated rollout: `python3 error_alert_config.py deploy --environment
  <dev|prod>` uses the same operation as CI, preserving existing recipients and
  production notification state. It disables the development policy before
  deploying, then updates the sink filter and managed policy fields.

The structured publisher and policy filter must be rolled out together.
Validate in development first, then deploy/reconcile production and check a
real log-to-notification path. Keep the existing raw-error alert policy as a
fallback: function, sink and policy updates are not atomic, and CI stops on any
failure. Development validation uses logs without sending SMS or email;
notification delivery is a production-only check. Live model, IAM, Eventarc retry
and SMS/email delivery are separate checks from the local suite.

### Local verification

Run `mvn clean verify` and `python3 -m unittest discover -s tests -v` here.
The five repository integration tests require a localhost Firestore emulator
via `FIRESTORE_EMULATOR_HOST`; they skip when it is absent. For example:

```bash
FIRESTORE_EMULATOR_HOST=127.0.0.1:8787 mvn -Dtest=ErrorAlertDedupRepositoryIntegrationTest test
```

Those tests exercise real transactions for concurrent claims, cooldowns, lease
expiry, ownership fencing, release/retry and the rolling daily budget. The
configuration tests use a fake `gcloud` executable and make no Cloud calls.
