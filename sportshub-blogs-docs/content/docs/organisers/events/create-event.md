---
title: Create Event
weight: 1
description: Create and publish a public or private event on SPORTSHUB.
prev: /docs/organisers/events
next: /docs/organisers/events/recurring-events
---

## Overview

Use the **Create Event** page to set up a single or recurring event. After you create an event, SPORTSHUB opens its page in Organiser Hub so you can add more ticket types, forms, promotions, or settings.

## Step-by-Step Event Creation

### 1. Open Create Event

![Create Event button in the navigation bar](/images/docs/organisers/events/create-event-button.png)

Select **Create Event** in the top navigation bar (or open [sportshub.net.au/event/create](https://www.sportshub.net.au/event/create)).

### 2. Choose Photos, Sport, and Visibility

![Event thumbnail and banner image options](/images/docs/organisers/events/create-event-images.jpg)

- **Event photos**: Select the photo area to upload or choose images from your gallery:
  - **Event Thumbnails**: Square (1:1) image shown on event cards.
  - **Event Images**: Widescreen (16:9) banner shown on the event page.
  - If you do not upload images, SPORTSHUB uses default images for your selected sport.
- **Sport**: Select the sport for your event.
- **Visibility**: Select **Public** (listed on the SPORTSHUB home page) or **Private** (accessible only by direct link).

> [!IMPORTANT]
> You cannot change an event between **Public** and **Private** after you create it.

### 3. Enter Event Details

![Example volleyball event with an $18 ticket price and 24 spots](/images/docs/organisers/events/create-event-details.png)

- **Event name**: Enter a clear title (up to 100 characters).
- **Start and End**: Set the start date, start time, end date, and end time. The registration closing time defaults to the start time, and you can change it later in Organiser Hub.
- **Location**: Search for the venue and select a suggestion from the dropdown list.
- **Description**: Select **Description** to add details such as skill level, equipment to bring, and venue instructions, then select **Done**.

### 4. Set Event Options

- **Ticket Price**: Enter `$0.00` for a free event, or enter a price of at least `$0.50` AUD for a paid event.
- **Capacity**: Set the maximum number of attendees.
- **Accept payments** (or **Accept bookings** for free events): Requires an active [Stripe connection](/docs/organisers/stripe/stripe-setup/). Turn this on to accept online bookings. Select this row to open the **Payments** (or **Bookings**) panel:
  - **Pass Stripe fee to customer** (paid events): Pass card and platform fees to players at checkout, or turn off to absorb them.
  - **Promotional codes** (paid events): Allow players to enter [Stripe promo codes](/docs/organisers/stripe/promo-codes/) at checkout.
  - **Pause bookings on create**: Create the event with bookings paused so you can finish setting up ticket types, forms, promotions, or [Booking Approval](/docs/organisers/events/booking-approval/) before players book.
- **Recurring**: Turn this on to set up a [recurring schedule](/docs/organisers/events/recurring-events/).

### 5. Publish

Select **Create Event**. SPORTSHUB creates the event, sends you a confirmation email, and opens the event in Organiser Hub.

## After You Create an Event

In [Organiser Hub](/docs/organisers/organiser-hub/manage-events/), you can:

- Add multiple ticket types and attach [Promotions](/docs/organisers/events/promotions/) on the **Details** tab
- Attach [Registration Forms](/docs/organisers/organiser-hub/forms/create-form/) on the **Forms** tab
- Turn on [Booking Approval](/docs/organisers/events/booking-approval/), **Show attendees on event page**, **Hide vacancy**, or **Max tickets per transaction** on the **Settings** tab
- Manage attendees, copy emails, download attendee lists, and organise teams on the **Registrations** tab
