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

- Set `WALLET_LINK_SIGNING_SECRET` to at least 32 random bytes encoded as base64. Use a separate secret in each environment. Rotation invalidates all outstanding links. Set `WALLET_PASS_ENDPOINT_URL` to the HTTPS function URL without a query or trailing slash. Set `NEXT_PUBLIC_WALLET_PASS_ENDPOINT_URL` to the same URL at frontend build time.
- For Apple, register a Pass Type ID. Set `APPLE_WALLET_PASS_TYPE_ID`, `APPLE_WALLET_TEAM_ID`, `APPLE_WALLET_CERT_P12_BASE64`, `APPLE_WALLET_CERT_PASSWORD` and `APPLE_WALLET_WWDR_CERT_BASE64`. Use an RSA pass certificate and its matching Apple intermediate. Monitor certificate expiry.
- For Google, enable the Wallet API and grant the service account issuer access. Set `GOOGLE_WALLET_ISSUER_ID` and `GOOGLE_WALLET_SERVICE_ACCOUNT_BASE64` (base64 of the service account JSON). Get publishing access before public use. Use separate issuers for test and production. Existing Google records retain their original details when a customer saves again.
- Keep credentials out of Git. The Java services use the existing environment configuration. Give the provider credentials only to the wallet endpoint. The email service needs the shared link secret, endpoint URL and provider flags. Set `APPLE_WALLET_ENABLED` or `GOOGLE_WALLET_ENABLED` to `true` only after you verify the corresponding provider. Both flags default to off.
- After operator approval, deploy `walletPassEndpoint` separately with the Java deployment script. Keep it out of automatic deployment until rollout approval. Disable query logging or redact signed URLs at the proxy and in analytics. Limit request rates before public use.
- Configure Loops PURCHASE and BOOKING_APPROVED templates to show a button only when its variable (`appleWalletUrl` or `googleWalletUrl`) exists. Link to `orderLink` without stripping the fragment. Disable click tracking on these links. Check that organiser copies still show the plain order link and no wallet buttons. Use approved badge assets for release.
- Verify real saves and QR values with one ticket, a mixed-status order and the largest supported order. The endpoint rejects more than 25 tickets. Check Google save link length and Apple bundle limits before enabling larger orders. Confirm old links, expired orders and disabled providers do not affect order viewing.
