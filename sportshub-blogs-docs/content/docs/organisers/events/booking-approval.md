---
title: Booking Approval
weight: 6
prev: /docs/organisers/events/event-settings
next: /docs/organisers/events/promotions
description: Require manual approval for bookings before attendees are confirmed and charged.
---

## Overview

Booking Approval lets you review each booking request before confirming it. Players select **Request to Book** instead of **Book Now**, and their card is not charged unless you approve them.

Use Booking Approval when you need to check skill level, membership, or registration form answers before confirming a spot.

## How It Works

### For Organisers

1. Turn on **Booking approval** on an event with an active Stripe connection.
2. Players submit booking requests through checkout.
3. Review requests in **Organiser Hub → your event → Registrations → Pending**.
4. Expand a request and select **Approve** or **Decline**.
5. You have **48 hours** to respond. Requests not reviewed within 48 hours decline automatically.

### For Players

- The booking button changes from **Book Now** to **Request to Book**.
- Checkout confirms that organiser approval is required and their card will not be charged until approved.
- After checkout, they receive an email confirming their request is pending.
- **If approved**: Their card is charged and they receive a booking confirmation email.
- **If declined or expired**: The hold on their card is released and the spot becomes available again.

## Turn On Booking Approval

Booking Approval requires an active [Stripe connection](/docs/organisers/stripe/stripe-setup/).

### On a Single Event

1. Open the event in [Organiser Hub](https://www.sportshub.net.au/organiser/v2/event/dashboard).
2. Select the **Settings** tab.
3. Under **Registration**, turn on **Booking approval**.

The change applies right away to new bookings.

> [!TIP]
> When creating a new event, turn on **Pause bookings on create** inside **Event Options → Payments** if you want to turn on **Booking approval** before players start booking.

### On a Recurring Event Template

1. Open the recurring event template in **Organiser Hub → Recurring events**.
2. Select the **Settings** tab.
3. Turn on **Booking approval**.

All future events created from that template will inherit the setting. Existing events do not change.

## Review Pending Requests

1. Open your event in Organiser Hub.
2. Select the **Registrations** tab. (If your event has pending requests, Organiser Hub opens **Registrations → Pending** automatically.)
3. Select the **Pending** sub-tab to view requests waiting for review.
4. Expand a request to check the attendee's name, contact details, ticket count, and form answers (**View responses**).
5. Select **Approve** to charge the card and confirm the spot, or **Decline** to release the card hold and return the spot to available tickets.

Approved requests move to the **Approved** sub-tab, and declined or expired requests move to the **Declined** sub-tab.

> [!NOTE]
> You have **48 hours** to approve or decline each request. Unreviewed requests decline automatically.
