---
title: Promo Codes
weight: 2
prev: /docs/organisers/stripe/stripe-setup
next: /docs/players
---

![Coupon settings in the Stripe dashboard](/images/docs/organisers/stripe/coupon-codes.jpg)

Promo codes let players type in a discount code on the Stripe checkout page. Create and manage promo codes in your Stripe dashboard, then turn them on for your SPORTSHUB events.

> [!NOTE]
> To offer automatic group deals or early bird discounts without a code, use [Promotions](/docs/organisers/events/promotions/) in Organiser Hub instead.

## Create a Promo Code in Stripe

1. Open [Stripe Coupons](https://dashboard.stripe.com/coupons/create) (or search for **coupons** in your Stripe dashboard).
2. Set up your discount:
   - **Discount type**: Choose a percentage off (for example, 20% off) or a fixed amount off (for example, $10 off).
   - **Customer-facing promo code**: Create the code players will enter (for example, `EARLY20` or `WELCOME10`).
   - **Expiry date and usage limits**: Set when the code expires and how many times players can use it.
3. Save your coupon and promo code in Stripe.

## Turn On Promo Codes in SPORTSHUB

![Promotional codes turned on under Checkout](/images/docs/organisers/stripe/promotional-codes-enabled.png)

- **When creating a paid event**: Under **Event Options**, select **Accept payments** to open the **Payments** panel, then turn on **Promotional codes**.
- **On an existing paid event**: Open the event in Organiser Hub, select the **Settings** tab, and turn on **Promotional codes** under **Checkout**.
- **On a recurring event template**: Open the template's **Settings** tab and turn on **Promotional codes** to allow promo codes on future events.

## Important Notes

- **Applies across your events**: Stripe promo codes work on any of your events where **Promotional codes** is turned on.

> [!WARNING]
> **100% discounts with passed-on fees**: If **Pass Stripe fee to customer** is turned on for an event, Stripe does not allow 100% promo code discounts. Turn off **Pass Stripe fee to customer** if you want to offer a 100% Stripe promo code, or use [Promotions](/docs/organisers/events/promotions/) in Organiser Hub.
