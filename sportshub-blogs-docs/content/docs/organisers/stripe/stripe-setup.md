---
title: Stripe Setup
weight: 1
prev: /docs/organisers/stripe
next: /docs/organisers/stripe/promo-codes
---

## What You Need Before Starting

Have these documents and details ready before you connect Stripe:

- **Government-issued ID**: Driver's licence, passport, or national ID card.
- **Personal details**: Full legal name, date of birth, phone number, and email address.
- **Bank account details**: Australian BSB and account number for payouts.
- **Business details (if applicable)**: ABN, business name, address, description, and website.

## Step-by-Step Setup

### 1. Open Settings in Organiser Hub

![Connect Stripe button in Organiser Hub settings](/images/docs/organisers/stripe/organiser-hub-personal-settings.png)

1. Open [Organiser Hub → Settings](https://www.sportshub.net.au/organiser/v2/settings).
2. Under Stripe payments, select **Connect Stripe**.

### 2. Log In or Sign Up with Stripe

![Stripe sign-in and account registration](/images/docs/organisers/stripe/stripe-login-register.png)

On the Stripe page, either:

- Log in with your existing Stripe account, or
- Create a new Stripe account.

### 3. Complete Stripe Onboarding

Follow Stripe's setup steps:

- **Business information** (if applicable): Select your business type and enter your ABN and business address.

  ![Business details Stripe asks for during setup](/images/docs/organisers/stripe/stripe-business-info.jpg)

- **Personal information**: Enter your full legal name, date of birth, and contact details.

  ![Personal details Stripe needs to verify your identity](/images/docs/organisers/stripe/stripe-personal-info.jpg)

  > [!NOTE]
  > Stripe requires a photo of your government-issued ID to enable payouts.

- **Bank and public details**: Add your Australian bank account (BSB and account number), payout schedule, and customer-facing business details.

  ![Bank account details for Stripe payouts](/images/docs/organisers/stripe/stripe-bank-info.jpg)

  > [!TIP]
  > If Stripe asks about Climate Contributions or Stripe Tax, you can skip them by selecting **No thanks** or **Not right now**.

### 4. Confirm Your Connection in SPORTSHUB

![Stripe settings showing Connected and Payouts active](/images/docs/organisers/stripe/stripe-integration-success.png)

Return to [Organiser Hub → Settings](https://www.sportshub.net.au/organiser/v2/settings) and check your Stripe panel:

- When ready, you will see **Connected**, **Payouts active**, and your **Stripe account ID**.
- If Stripe shows your account as ready but SPORTSHUB still shows **Payouts inactive**, select **Resync** (or **Continue Stripe setup**) to update your payout status.
- Use **Open dashboard** at any time to open your Stripe dashboard.

### 5. Check Paid Event Creation

![Event Options with a ticket price of $18 and Accept payments on](/images/docs/organisers/stripe/create-paid-event-test.png)

Open **Create Event** and check that **Accept payments** is available under **Event Options**. You can now publish paid events and accept online bookings.

## Need Help?

If you run into trouble during setup, [contact SPORTSHUB](/docs/contact-us/).
