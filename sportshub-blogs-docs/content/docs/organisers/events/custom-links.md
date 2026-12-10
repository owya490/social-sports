---
title: Custom Links
weight: 3
prev: /docs/organisers/events/recurring-events
next: /docs/organisers/events/event-collections
---

## Overview

Custom links give your events short, readable URLs that are easier to share than default event IDs. For example:

`https://www.sportshub.net.au/event/<username>/weekly-tennis`

## Create a Custom Link

1. Open [Organiser Hub → Custom event links](https://www.sportshub.net.au/organiser/v2/event/custom-links).
2. Select **Add link**.
3. Fill in the link details and select **Save**.

![custom-links](/images/docs/organisers/events/custom-links.png)

## Link Fields and Rules

### Name

Enter a name (3 to 50 characters) to help you identify this link in Organiser Hub.

### Slug

The slug is the last part of your URL (`.../event/<username>/<slug>`). It must follow these rules:

- 3 to 30 characters long
- Lowercase letters, numbers, and hyphens only
- No spaces or special characters
- Cannot start or end with a hyphen (`-`), and cannot contain consecutive hyphens (`--`)
- Unique across your custom links

**Good examples:** `weekly-tennis`, `friday-soccer`, `badminton-club`

**Avoid:** `Weekly Tennis` (spaces and uppercase), `tennis@club` (special character), `-tennis` (leading hyphen)

### What It Opens

Choose whether the link points to a single event or a recurring series:

| Type | What It Opens | Best For |
| --- | --- | --- |
| **Event** | A single active event (public or private) | One-off sessions or tournaments |
| **Series** | An active recurring event template | Weekly, fortnightly, or monthly sessions |

For a **Series** link, SPORTSHUB automatically redirects players to the latest upcoming event in that series. You can keep sharing the same link without updating it each week.

## Manage Existing Links

On the **Custom event links** page, you can:

- Select the copy icon on any row to copy the full URL
- Select a link to edit its name, slug, or destination, or select **Delete** to remove it
