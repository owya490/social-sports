# Recurring events rework

**Status:** Proposal, not yet approved by the team (13 December 2026).

## Summary

Organisers cannot see the future sessions of a recurring series, and they cannot cancel one date ahead of time. For example, ANU Badminton wants to cancel the Monday 22 February session months before it opens. The cause is the data model: a series stores a rule, and the cron creates each session on one exact day only. We propose to store the list of dates, create sessions from that list with a safer cron, and convert existing series in place.

## Background

- A **series** is a [recurrence template](https://github.com/owya490/social-sports/blob/4508d01e14d3d95db5020a3006d3b8b243823761/functions/lib/functions/src/main/java/com/functions/events/models/RecurrenceData.java#L16-L31). It stores the base event, a frequency (weekly, fortnightly or monthly), a count, and "create N days before". The server [expands the rule](https://github.com/owya490/social-sports/blob/4508d01e14d3d95db5020a3006d3b8b243823761/functions/lib/functions/src/main/java/com/functions/events/services/RecurringEventsService.java#L153-L176) into `allRecurrences`. It records each created session in `pastRecurrences` (key: a Sydney time string, value: event ID).
- A **session** is one real event created from a series. It has bookings, tickets and payments like any other event.
- The **create date** of a session is its start date minus N days. A daily cron at 00:00 Sydney time creates a session only when [today is exactly](https://github.com/owya490/social-sports/blob/4508d01e14d3d95db5020a3006d3b8b243823761/functions/lib/functions/src/main/java/com/functions/events/services/RecurringEventsCronService.java#L196-L214) its create date.
- The [organiser calendar](https://github.com/owya490/social-sports/blob/4508d01e14d3d95db5020a3006d3b8b243823761/frontend/components/organiser/v2/calendar/OrganiserEventsCalendarView.tsx#L43) shows only sessions that exist.

## What goes wrong

1. An organiser cannot see or cancel a future session, because it does not exist until its create date. The only option is to delete it after the cron creates it.
2. If the cron misses a day, the sessions due that day are never created. One failing series also [stops the run](https://github.com/owya490/social-sports/blob/4508d01e14d3d95db5020a3006d3b8b243823761/functions/lib/functions/src/main/java/com/functions/events/services/RecurringEventsCronService.java#L52-L59) for every series after it.
3. An edit [recalculates all dates](https://github.com/owya490/social-sports/blob/4508d01e14d3d95db5020a3006d3b8b243823761/functions/lib/functions/src/main/java/com/functions/events/services/RecurringEventsService.java#L75) from the new start time, but the `pastRecurrences` keys stay the same. Suppose an organiser changes the start time and also lowers N. A session that already exists then gets a new key and a create date that is still ahead, so the cron can create a second open session on that day. We found this from the code. We did not see it in prod.
4. The server steps dates [in UTC](https://github.com/owya490/social-sports/blob/4508d01e14d3d95db5020a3006d3b8b243823761/functions/lib/functions/src/main/java/com/functions/events/services/RecurringEventsService.java#L160-L172). A 7pm Sydney session moves by one hour after a daylight saving change. A Brisbane session (no daylight saving) moves by one hour twice a year.
5. An edit writes the series to the path that matches the client's `isActive` and `isPrivate` values ([write](https://github.com/owya490/social-sports/blob/4508d01e14d3d95db5020a3006d3b8b243823761/functions/lib/functions/src/main/java/com/functions/events/repositories/RecurrenceTemplateRepository.java#L95-L103)), outside a transaction. It never deletes the old copy. After private to public, lookups [read Active/Private first](https://github.com/owya490/social-sports/blob/4508d01e14d3d95db5020a3006d3b8b243823761/functions/lib/functions/src/main/java/com/functions/events/repositories/RecurrenceTemplateRepository.java#L48-L60), so the cron keeps using the stale copy. An edit can also bring back an Active copy just after the cron [moved the series to Inactive](https://github.com/owya490/social-sports/blob/4508d01e14d3d95db5020a3006d3b8b243823761/functions/lib/functions/src/main/java/com/functions/events/services/RecurringEventsCronService.java#L168-L194). We did not read prod to count these.

## Why it is like this

- The first version (2024) stored a rule. Later fixes patched single paths: the missing first session ([#638](https://github.com/owya490/social-sports/pull/638)) and daylight saving drift ([#683](https://github.com/owya490/social-sports/pull/683)). Both are still open. The 12 October review of #683 found duplicates when old schedules were recalculated.
- The draft [#631](https://github.com/owya490/social-sports/pull/631) stores an explicit list of dates and adds a catch-up cron. We keep that idea. We do not take #631 as it is: it builds event IDs from IDs that the browser sends, and it runs the old and new engines side by side. We reuse its validation rules and calendar editor in small PRs from `master`.
- [Firestore rules](https://github.com/owya490/social-sports/blob/4508d01e14d3d95db5020a3006d3b8b243823761/firestore.rules#L100-L103) let anyone read and write every series. [#716](https://github.com/owya490/social-sports/pull/716) (draft) fixes this.

## Proposal

In this proposal a **date** is one entry in a series. A session exists only after the cron or a save creates it.

- **Part 1: Store the dates, not the rule.** A series stores a map keyed by local date, for example `"2027-02-22": {status, eventId}`. The status is `scheduled`, `created` or `cancelled`. The series also stores one start time, one IANA time zone, "create N days before", and its reserved slots.
  - The time zone is the organiser's browser zone when they create the series. Existing series use `Australia/Sydney`. There is no zone picker. We turn a date and time into an instant only when we create the session, so daylight saving can no longer move a session.
  - "Weekly on Mondays" becomes a helper in the editor that fills in dates. Organisers can also pick dates on a calendar. The backend never reads the pattern.
  - The helper generates dates in the series time zone. The [current helper](https://github.com/owya490/social-sports/blob/4508d01e14d3d95db5020a3006d3b8b243823761/frontend/services/src/recurringEvents/recurringEventsService.ts#L174-L196) uses the browser zone and `setMonth`, so 31 January plus one month gives 3 March.
  - The server validates every save: the owner comes from the auth token, at most 99 scheduled dates, no new dates in the past, and no client changes to created dates.
- **Part 2: Create sessions safely.** A date is **due** when it is `scheduled`, its create date is today or earlier, and its registration deadline is still in the future. The cron creates every due date. A scheduled date whose deadline has passed shows as "not created". We store no extra state for it.
  - The cron still runs at 00:00 Sydney time and uses the Sydney date as "today". Perth sessions open a few hours early. We accept that.
  - One short transaction per session, as today. It creates the event and appends it to event collections. Reserved slots run after it, as [today](https://github.com/owya490/social-sports/blob/4508d01e14d3d95db5020a3006d3b8b243823761/functions/lib/functions/src/main/java/com/functions/events/services/RecurringEventsCronService.java#L150-L166). No emails or Stripe calls run inside the transaction.
  - The server derives the event ID from the series ID and the date. The transaction uses `create` on `EventsMetadata/{eventId}`, not [`set`](https://github.com/owya490/social-sports/blob/4508d01e14d3d95db5020a3006d3b8b243823761/functions/lib/functions/src/main/java/com/functions/events/handlers/CreateEventHandler.java#L109). If the ID already exists, the transaction fails. It never overwrites a live session and its bookings.
  - Each series runs in its own try/catch.
  - A date that is still `scheduled` the day after its create date is **missed**. The cron logs an ERROR for it. ERROR logs reach the team by SMS through the [error alert sink](https://github.com/owya490/social-sports/blob/4508d01e14d3d95db5020a3006d3b8b243823761/functions/lib/functions/error_alert_config.py#L18-L29). The action is to check the cron, and to tell the organiser if a session will not run.
  - Each session stores `recurrenceTemplateId` and its date. [Event duplication](https://github.com/owya490/social-sports/blob/4508d01e14d3d95db5020a3006d3b8b243823761/frontend/services/src/events/eventsUtils/duplicateEventUtils.ts#L58-L75) removes both fields.
- **Part 3: Make edits safe.** Each edit runs in one transaction. It reads the series again, rejects a stale `version` number (for example, a second browser tab), merges by date on the server, and writes.
  - When the editor sends a new list of dates, scheduled dates change. Cancelled dates stay cancelled. Created dates stay as they are.
  - Every move between paths (public and private, Active and Inactive) writes the new copy and deletes the old one in the same transaction. The cron moves a series to Inactive only when the series, read again in that transaction, has no scheduled date left.
- **Part 4: Organiser experience.**
  - The calendar shows scheduled dates next to sessions.
  - An organiser can cancel a scheduled date and undo it later.
  - To cancel a created date, the organiser uses the existing [delete flow](https://github.com/owya490/social-sports/blob/4508d01e14d3d95db5020a3006d3b8b243823761/frontend/components/organiser/v2/event-hub/EventHubSettings.tsx#L163-L164). It lists the attendees, emails them, and [tells the organiser to handle refunds](https://github.com/owya490/social-sports/blob/4508d01e14d3d95db5020a3006d3b8b243823761/frontend/components/organiser/event/settings/DeleteEventModal.tsx#L116). It now also marks the date `cancelled`. This cannot be undone.
  - Before a save, the editor shows a diff of dates added and removed. It labels dates that "open for booking immediately".
  - The diff also lists created dates that no longer fit the new pattern, for example "Mon 11 Jan is already published and stays", with a cancel button.
  - A save creates any due date, then opens the series page. Today the create page [shows a failure](https://github.com/owya490/social-sports/blob/4508d01e14d3d95db5020a3006d3b8b243823761/frontend/app/%28footer%29/event/create/page.tsx#L126-L127) when it gets no first event.
  - A custom link for a series opens the next created session that has not started. A public GAC endpoint finds it when the link opens ([precedent](https://github.com/owya490/social-sports/blob/4508d01e14d3d95db5020a3006d3b8b243823761/functions/lib/functions/src/main/java/com/functions/global/models/EndpointType.java#L86-L89)), because after #716 only owners can read a series. The cron stops [rewriting links](https://github.com/owya490/social-sports/blob/4508d01e14d3d95db5020a3006d3b8b243823761/functions/lib/functions/src/main/java/com/functions/events/services/RecurringEventsCronService.java#L117).
- **Part 5: Convert existing series in place.** No separate script writes to prod. The new code converts an old series the first time it touches it, inside the same transaction. The first cron run therefore converts every active series.
  - It matches each `pastRecurrences` entry to its Sydney date. An entry that matches no date in `allRecurrences` (an **orphan**) becomes a `created` date. If two entries fall on one date, the conversion keeps the first and logs an ERROR.
  - Dates that the old cron should have created but did not become `cancelled`. The organiser may already have made a replacement event by hand.
  - The conversion only adds fields. Old fields stay for open browser tabs and for rollback. Until the cleanup, the new code also writes the old `pastRecurrences` key for every created and cancelled date. It takes the key from the old `allRecurrences` entry for that date. Then the old cron skips those dates after a rollback.
- **Prerequisite: land #716 first.** While anyone can write to a series, no server check holds.

**Rollout.** Each deploy needs approval.

1. Land #716 after testing on dev.
2. Deploy the new backend in log-only mode. Each day it logs what it would convert and create, while the old cron still runs. Compare the two for a few days.
3. In one merge, turn on the new cron and the conversion, and ship the new editor, calendar and cancel flow. The backend rejects edits in the old format with "refresh the page".
4. Later, remove the old fields and close #631, #638 and #683.

## How we validate

1. **Unit tests.** Jest for the editor's date helper (daylight saving, Brisbane, Perth, 29 to 31 day months). Java for the due rule, the edit merge and the conversion. Today the Java date test [asserts nothing](https://github.com/owya490/social-sports/blob/4508d01e14d3d95db5020a3006d3b8b243823761/functions/lib/functions/src/test/java/com/functions/events/services/RecurringEventsServiceTest.java#L17-L24).
2. **Emulator run.** Run the cron day by day over a range of dates in the Firestore emulator. Java repository tests [already run there](https://github.com/owya490/social-sports/blob/4508d01e14d3d95db5020a3006d3b8b243823761/functions/lib/functions/README.md#L238). Check that each date is created once, that retries and edits during a run make no duplicates, that cancelled dates are skipped, and that a second create fails.
3. **Dry-run report** on prod data, read only. It lists what each series becomes, orphans, dates that drifted, and dates the old cron missed.
4. **Dev checklist:** create a series, cancel a date ahead, cancel a session with bookings, change the pattern, change visibility, open a custom link.

## Why not other options

- **Rule plus exceptions (iCal RRULE, EXDATE, RDATE).** TypeScript and Java must expand the rule the same way. Picked dates need more exception lists.
- **Create every session up front, hidden.** Every reader of events (listings, search, reminders, links, collections) must filter hidden sessions. A daily job must still publish them.
- **One document per date.** More reads and writes for no gain at 99 dates. This is the fallback if a series document gets too large or too busy.
- **Run the old and new engines side by side** (as #631 does). Two code paths until every old series ends, and old series keep their bugs.

## Not in scope

Series with no end, automatic refunds, reminder emails for sessions created after the [12:00 reminder run](https://github.com/owya490/social-sports/blob/4508d01e14d3d95db5020a3006d3b8b243823761/functions/lib/emails/email_reminder.py#L230-L233) for the next day, bulk edits of created sessions, a different time for one date, alerts when Cloud Scheduler stops, and one storage path for all series.

## Open questions

- [#657](https://github.com/owya490/social-sports/pull/657) proposes `evt_` plus ULID event IDs. The derived ID format must match whichever format wins.
- The dry-run report needs read-only access to prod. Brian approves this before it runs.
