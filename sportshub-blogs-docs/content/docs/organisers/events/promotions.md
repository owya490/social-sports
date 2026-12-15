---
title: Promotions
weight: 7
prev: /docs/organisers/events/booking-approval
next: /docs/organisers/organiser-hub
description: Create reusable group deals and early bird discounts and apply them automatically to ticket types at checkout.
---

## Overview

Promotions let you apply automatic discounts to paid event ticket types. You create a promotion once in Organiser Hub and attach it to any ticket type on your events. Players do not enter a code at checkout.

> [!NOTE]
> Looking for code-based coupons that players type in during Stripe checkout? See [Promo Codes](/docs/organisers/stripe/promo-codes).

## Promotion Types

### Group deal

A group deal applies to every complete group of tickets in one booking. The minimum group size is 2 tickets.

- **Flat ($)**: Deducts a fixed AUD amount for each complete group. For example, $5 off every 2 tickets takes $5 off a booking of 2 or 3 tickets, and $10 off a booking of 4 tickets.
- **Percent (%)**: Deducts a whole percentage (1% to 100%) from the grouped tickets only. Extra tickets outside a complete group stay at regular price.

### Early bird

An early bird promotion applies to bookings made before a set date and time (**Ends at**). The discount stops automatically once that time passes.

- **Flat ($)**: Deducts a fixed AUD amount from each ticket in the booking.
- **Percent (%)**: Deducts a whole percentage (1% to 100%) from the booking total.

## Create a Promotion

1. Open [Organiser Hub](https://www.sportshub.net.au/organiser/v2/promotions) and select **Promotions**.
2. Select **New promo**.
3. Enter a **Name**. Players see this name in checkout when the discount applies.
4. Select **Group deal** or **Early bird**.
5. Select **Flat ($)** or **Percent (%)** as the **Discount type** and enter the amount.
6. Set **Tickets per group** (for Group deal) or **Ends at** (for Early bird).
7. Select **Save**.

New promotions are active immediately.

## Attach a Promotion to an Event

### Single events

1. Open the event in Organiser Hub.
2. On the **Details** tab, select **Manage tickets**.
3. Under **Promos**, select **Add**.
4. Select the **Ticket type** and **Promo**, then select **Add**.

To remove a promotion from a ticket type, select **Remove** next to it under **Promos**.

### Recurring events

1. Open the recurring event template in Organiser Hub.
2. On the **Details** tab, select **Manage tickets**.
3. Under **Promos**, attach promotions to the template's ticket types.

New events in the series automatically use those promotions. Existing events do not change.

### Duplicating events

When you duplicate an event, SPORTSHUB copies its attached promotions to the matching ticket types on the new event.

## Edit, Pause, or Delete a Promotion

Open **Organiser Hub → Promotions** and select any promotion to manage it:

- **Edit**: Update the name, type, discount amount, group size, or end date, then select **Save**.
- **Pause**: Turn **Active** off and select **Save**. Inactive promotions do not apply at checkout and do not appear in the picker when adding promotions to ticket types.
- **Delete**: Select **Delete** to remove the promotion permanently. Events that still reference a deleted promotion skip it at checkout.

## How Checkout Calculates Discounts

When a player selects tickets and opens **Checkout**, SPORTSHUB calculates all active promotions attached to that ticket type. The checkout summary shows the subtotal, each applied promotion name, the discount amount, and the final total.

- **Using multiple discounts together**: You can attach more than one promotion to a ticket type. Promotions apply in the order you attach them, and each discount applies to the remaining total.
- **Payment methods**: Discounts apply across card payments (Stripe), Pyng, and Booking Approval.
- **Full discounts**: If discounts reduce the total to $0.00, the booking completes as a free order with no card charge.
- **Minimum paid total**: If a discounted total is above $0.00, the final total stays at or above Stripe's $0.50 minimum charge, and per-ticket prices align to whole cents.
- **Free ticket types**: Promotions do not apply to ticket types priced at $0.00.
