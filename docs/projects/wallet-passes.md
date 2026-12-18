# SPORTSHUB wallet passes

## First release

Customers can save approved tickets from their purchase or booking approval email and from the existing purchaser order page. Leave payment, order creation, fulfilment, waitlists and the checkout success page unchanged.

1. Add Apple and Google links to the purchaser's Loops variables. Keep the original variables for organiser copies. Sign only the order ID with HMAC-SHA256. Put this proof in the purchaser order link fragment so the browser does not send it to the page server. An order ID alone cannot grant wallet access. Treat forwarded links as access to all approved tickets in that order.
2. On the order page, show both wallet buttons when the customer opens the signed link and has approved tickets. Keep old links usable for viewing orders.
3. On each download, check the signature before reading Firestore. The token has no expiry. Use the current event date in Firestore to reject downloads after the event’s last day. Require an approved order, matching ticket ownership, one active event and at least one approved ticket. Exclude rejected and pending tickets. Use the ticket ID as the QR value and label the buyer as purchaser. Expire passes at the end of the event's last day in Sydney time.
4. Sign a single Apple pass or a bundle. Create Google event classes and ticket objects through the Wallet API and sign a save link with object IDs. Reuse IDs for repeat downloads.
5. Test email isolation, invalid links, ticket eligibility, provider output and page visibility. Verify one and multiple tickets on iPhone and Android before enabling customer emails.

## Later releases

Add checkout success buttons only after testing order lookup with delayed payment notifications. Plan ticket transfers, per-order link revocation, event time zones and updates to saved passes separately. Static passes can show old details after a change or refund. Check admission against live ticket records and record each check-in atomically.

## Enable the first release

The backend uses four wallet settings. It derives the function URL from the existing `PROJECT_NAME` and the region `australia-southeast1`. The order page uses the existing Cloud Functions host for its environment. Check that the function URL works before sending links.

| Setting | Where to set it |
| --- | --- |
| `WALLET_LINK_SIGNING_SECRET` | Use the same secret for email and wallet functions. Generate 32 random bytes and encode them in base64. Use a different secret in each environment. Rotation invalidates existing links. |
| `GOOGLE_WALLET_ISSUER_ID` | Set the numeric issuer ID on the wallet endpoint after configuring IAM. |
| `APPLE_WALLET_CERT_P12_BASE64` | Set the encrypted RSA pass certificate export on the wallet endpoint. |
| `APPLE_WALLET_CERT_PASSWORD` | Set a strong export password only on the wallet endpoint. Keep it out of the shared environment file. |

Keep secrets in Secret Manager. Configure the endpoint before enabling links in email. Email functions generate both links even if a provider is not ready. Replace any test links that used the old token format. The certificate subject supplies the Pass Type ID (UID) and Team ID (OU). Check that Apple WWDR G4 issued the certificate. Monitor both expiry dates. The bundled [Apple intermediate](https://www.apple.com/certificateauthority/AppleWWDRCAG4.cer) expires on 10 December 2030.

### Set up keyless Google Wallet signing

Create an issuer in the [Google Pay & Wallet Console](https://pay.google.com/business/console/). Use separate issuers for test and production. For each environment, use the following project and [GitHub Actions repository variable](https://github.com/owya490/social-sports/settings/variables/actions).

| Project | Numeric issuer ID variable |
| --- | --- |
| `socialsports-44162` | `GOOGLE_WALLET_DEV_ISSUER_ID` |
| `socialsportsprod` | `GOOGLE_WALLET_PROD_ISSUER_ID` |

1. Enable the APIs and create the signing account once per project. Change the project for production.

   ```bash
   PROJECT=socialsports-44162
   SIGNER="sportshub-wallet@${PROJECT}.iam.gserviceaccount.com"
   gcloud services enable walletobjects.googleapis.com iamcredentials.googleapis.com --project "$PROJECT"
   gcloud iam service-accounts create sportshub-wallet --project "$PROJECT"
   ```

2. In the issuer console, invite the signing account email as a Developer. Add demo test accounts. Request publishing access before public use.
3. Grant the wallet endpoint's runtime identity permission to impersonate the signer. Use a dedicated runtime identity where possible. The lookup below requires an existing endpoint. Before first deployment, use the intended runtime account email instead.

   ```bash
   RUNTIME=$(gcloud functions describe walletPassEndpoint --gen2 --region australia-southeast1 \
     --project "$PROJECT" --format='value(serviceConfig.serviceAccountEmail)')
   gcloud iam service-accounts add-iam-policy-binding "$SIGNER" --project "$PROJECT" \
     --member="serviceAccount:${RUNTIME}" --role=roles/iam.serviceAccountTokenCreator
   ```

4. Set the numeric issuer ID variable and deploy again. Actions passes it to the wallet endpoint as `GOOGLE_WALLET_ISSUER_ID`. Cloud Run uses its runtime credentials for short-lived tokens and IAM signing. No Google private key file is needed.
5. Test with an approved order. Repeat saves reuse existing Google records. An absent issuer ID allows Apple deployment but Google links will return an unavailable response. Configure Google before sending those links to customers.

### GitHub Actions and Apple Wallet

Use the repository secrets `APPLE_WALLET_CERT_P12_BASE64` and `APPLE_WALLET_CERT_PASSWORD` for both projects. The workflow maps `WALLET_LINK_DEV_SIGNING_SECRET` in development and `WALLET_LINK_PROD_SIGNING_SECRET` in production to `WALLET_LINK_SIGNING_SECRET`. Keep the two signing secrets different.

Enable Secret Manager in each target project. The deploy identity needs permission to list and create secrets, list versions, read current values and add versions. The workflow creates missing secrets, reuses unchanged versions and binds numeric versions. It does not grant IAM roles. Give the wallet runtime identity Secret Manager Secret Accessor on the three secrets. Email functions need access only to the signing secret. Use separate runtime identities to enforce that boundary. If you grant permissions per secret, create the secrets and grant access before the first deployment.

After merge and operator approval, open **Actions → Deploy cloud functions to Cloud Run and Firebase → Run workflow** on `master`. A manual run deploys only the development wallet endpoint. It skips the email functions, payment handlers, schedulers, Firebase and production. If email links are already live, rotate the signing secret in a full release so the senders and endpoint use the same version.

Each deployment triggered by a push to `master` releases the wallet endpoint in both projects before the email functions. Configure Secret Manager permissions and all four GitHub secrets before merging. A failed wallet deployment stops subsequent Java deployment steps for that environment.

### Rollout

- Disable query logging or redact signed URLs at the proxy and in analytics. Limit request rates before public use.
- Configure Loops PURCHASE and BOOKING_APPROVED templates to show a button only when its variable (`appleWalletUrl` or `googleWalletUrl`) exists. Link to `orderLink` without stripping the fragment. Disable click tracking on these links. Check that organiser copies still show the plain order link and no wallet buttons. Use approved badge assets for release.
- Verify real saves and QR values with one ticket, a mixed-status order and the largest supported order. The endpoint rejects more than 25 tickets. Check Google save link length and Apple bundle limits before enabling larger orders. Confirm old links, expired orders and provider errors do not affect order viewing.
