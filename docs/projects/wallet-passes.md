# SPORTSHUB wallet passes

## First release

Customers can save approved tickets from their purchase or booking approval email and from the existing purchaser order page. Leave payment, order creation, fulfilment, waitlists and the checkout success page unchanged.

1. Add Apple and Google links to the purchaser's Loops variables. Keep the original variables for organiser copies. Sign the order ID, enabled providers and expiry with HMAC-SHA256. Put this proof in the purchaser order link fragment so the browser does not send it to the page server. An order ID alone cannot grant wallet access. Treat forwarded links as access to all approved tickets in that order.
2. On the order page, show buttons for the enabled providers when the customer opens the signed link and has approved tickets. Keep old links usable for viewing orders.
3. On each download, check the signature and expiry before reading Firestore. Require an approved order, matching ticket ownership, one active event and at least one approved ticket. Exclude rejected and pending tickets. Use the ticket ID as the QR value and label the buyer as purchaser. Expire passes at the end of the event's last day in Sydney time.
4. Sign a single Apple pass or a bundle. Create Google event classes and ticket objects through the Wallet API and sign a save link with object IDs. Reuse IDs for repeat downloads.
5. Test email isolation, invalid links, ticket eligibility, provider output and page visibility. Verify one and multiple tickets on iPhone and Android before enabling customer emails.

## Later releases

Add checkout success buttons only after testing order lookup with delayed payment notifications. Plan ticket transfers, per-order link revocation, event time zones and updates to saved passes separately. Static passes can show old details after a change or refund. Check admission against live ticket records and record each check-in atomically.

## Enable the first release

The backend uses four wallet settings. It derives the function URL from the existing `PROJECT_NAME` and the region `australia-southeast1`. The order page uses the existing Cloud Functions host for its environment. Check that the function URL works before sending links.

| Setting | Where to set it |
| --- | --- |
| `WALLET_LINK_SIGNING_SECRET` | Use the same secret for email and wallet functions. Generate 32 random bytes and encode them in base64. Use a different secret in each environment. Rotation invalidates existing links. |
| `GOOGLE_WALLET_ISSUER_ID` | Set the numeric issuer ID on email and wallet functions after configuring IAM. Omit it to disable Google. |
| `APPLE_WALLET_CERT_P12_BASE64` | Set the encrypted RSA pass certificate export on email and wallet functions. Omit it to disable Apple. |
| `APPLE_WALLET_CERT_PASSWORD` | Set a strong export password only on the wallet endpoint. Keep it out of the shared environment file. |

Keep secrets in Secret Manager. Configure the endpoint before enabling links in email. Email functions use the presence of the encrypted export to show Apple links. Only the endpoint needs to decrypt it. The certificate subject supplies the Pass Type ID (UID) and Team ID (OU). Check that Apple WWDR G4 issued the certificate. Monitor both expiry dates. The bundled [Apple intermediate](https://www.apple.com/certificateauthority/AppleWWDRCAG4.cer) expires on 10 December 2030.

### Set up keyless Google Wallet signing

1. Enable the Google Wallet API and IAM Service Account Credentials API in each project.
2. Create `sportshub-wallet@PROJECT_ID.iam.gserviceaccount.com` with the actual project ID. Grant it Developer access in the Google Wallet issuer console. Use separate test and production issuers.
3. Grant the wallet endpoint's Cloud Run runtime service account `roles/iam.serviceAccountTokenCreator` on that signer account only. Use a dedicated runtime identity to keep the permission separate from other functions.
4. Cloud Run supplies Application Default Credentials. The endpoint impersonates the signer for a ten-minute Wallet API token and uses IAM to sign the save link. No Google private key file is needed.
5. Verify saves with an authorised test user and request publishing access before public use. Repeat saves reuse existing Google records and retain their original details.

### GitHub Actions and Apple Wallet

Use the repository secrets `APPLE_WALLET_CERT_P12_BASE64` and `APPLE_WALLET_CERT_PASSWORD` for both projects. The workflow maps `WALLET_LINK_DEV_SIGNING_SECRET` in development and `WALLET_LINK_PROD_SIGNING_SECRET` in production to `WALLET_LINK_SIGNING_SECRET`. Keep the two signing secrets different.

Enable Secret Manager in each target project. The deploy identity needs permission to list and create secrets, list versions, read current values and add versions. The workflow creates missing secrets, reuses unchanged versions and binds numeric versions. It does not grant IAM roles. Give the wallet runtime identity Secret Manager Secret Accessor on the three secrets. Email functions need access only to the encrypted export and signing secret. Use separate runtime identities to enforce that boundary. If you grant permissions per secret, create the secrets and grant access before the first deployment.

After merge and operator approval, open **Actions → Deploy cloud functions to Cloud Run and Firebase → Run workflow** on `master`. A manual run deploys only the development wallet endpoint. It skips the email functions, payment handlers, schedulers, Firebase and production. If email links are already live, rotate the signing secret in a full release so the senders and endpoint use the same version.

For automatic releases on pushes to `master`, set the repository variable `WALLET_ROLLOUT` to `dev` for development only or `all` for both projects. This deploys the endpoint first and binds the email secrets to the existing email senders. Leaving it unset skips wallet updates and preserves any existing bindings. Removing this variable does not revoke credentials or disable existing links.

### Rollout

- Disable query logging or redact signed URLs at the proxy and in analytics. Limit request rates before public use.
- Configure Loops PURCHASE and BOOKING_APPROVED templates to show a button only when its variable (`appleWalletUrl` or `googleWalletUrl`) exists. Link to `orderLink` without stripping the fragment. Disable click tracking on these links. Check that organiser copies still show the plain order link and no wallet buttons. Use approved badge assets for release.
- Verify real saves and QR values with one ticket, a mixed-status order and the largest supported order. The endpoint rejects more than 25 tickets. Check Google save link length and Apple bundle limits before enabling larger orders. Confirm old links, expired orders and disabled providers do not affect order viewing.
