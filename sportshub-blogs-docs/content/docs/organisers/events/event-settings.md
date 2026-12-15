---
title: Event Settings
weight: 5
prev: /docs/organisers/events/event-collections
next: /docs/organisers/events/booking-approval
---

## Overview

Event settings control how players view and book your event. Open any event (or recurring event template) in [Organiser Hub](https://www.sportshub.net.au/organiser/v2/event/dashboard) and select the **Settings** tab. Changes save automatically.

On a recurring event template, setting changes apply only to future events generated from that template. Existing events stay unchanged.

## Registration

- **Registration (Open / Paused)**: Pause new bookings while keeping the event page visible.
- **Payments** (or **Bookings** for free events): Turn online checkout on or off. Requires an active [Stripe connection](/docs/organisers/stripe/stripe-setup/). When turned off, the event page shows **Contact Now** instead of **Book Now**.
- **Booking approval**: Require manual organiser approval before confirming bookings and charging players. Requires an active Stripe connection. See [Booking Approval](/docs/organisers/events/booking-approval/) for full details.

## Checkout (Paid Events Only)

These settings require an active Stripe connection:

- **Pass Stripe fee to customer**: Add card processing and platform fees at checkout for the player to pay. Turn this off to absorb the fees yourself.
- **Promotional codes**: Allow players to enter [Stripe promo codes](/docs/organisers/stripe/promo-codes/) during Stripe checkout.

## Visibility

### Hide Vacancy

Turn on **Hide vacancy** to hide the remaining ticket count on the public event page. Players still see when an event is sold out.

### Show Attendees on Event Page

Turn on **Show attendees on event page** to display a **Who's going** section on the public event page.

- **What players see**: Each attendee appears with an initial avatar and their full name (up to 6 attendees in the desktop preview and 8 on mobile, with a **View all** button for larger lists).
- **Privacy**: Only full names appear. Email addresses, phone numbers, ticket types, and payment details are never shown. This setting is off by default.

## Limits

- **Max tickets per transaction**: Set the maximum number of tickets one player can book in a single order (up to the event capacity).

## Danger Zone

When you select **Delete event** and confirm, SPORTSHUB deletes the event and emails registered attendees. You cannot undo this.

> [!IMPORTANT]
> Deleting an event does **not** refund players. If anyone paid for tickets, issue their refunds separately.
