# Ticket count checks

Use this procedure when an event sells more tickets than its capacity, or when
its vacancy looks wrong. The procedure only reads production data.

## Access

- The production project is `socialsportsprod`. The development project is
  `socialsports-44162`.
- You need a gcloud account that can read logs in the project.
- If access is denied, ask the operator which account to use. Do not change
  accounts without approval. Do not use the `functions_key*.json` files.
- The logs contain customer names and emails. Keep the output in `.tmp/`, do not
  paste personal data into reports, and delete the output after the check.

## 1. Read the logs

Replace the event ID, the start time and the account. Start before the event was
created. Log times are in UTC.

```bash
gcloud logging read 'timestamp>="2026-12-16T00:00:00Z" AND "event_<id>"' --project=socialsportsprod --account=<approved-account> --order=asc --limit=5000 --format=json > .tmp/event-logs.json
```

If the output has 5000 entries, it is not complete. Use shorter time ranges.

## 2. Count the tickets

Read the entries in time order. Keep a count of paid tickets and the expected
vacancy.

| Log text | Effect |
| --- | --- |
| `Reduced vacancy from X to Y` | Reserved slots: tickets are created and vacancy decreases |
| `Reserved N tickets ... (vacancy: X -> Y)` | Checkout hold: vacancy decreases |
| `Completed session_metadata` | Payment: the hold becomes tickets, and vacancy does not change |
| `Expired session metadata` | The hold ends and vacancy increases |
| `Added attendee: ... ticketCount=N` | Manual add: vacancy decreases |
| `Setting attendee tickets ... numTickets: N` | The order now has N tickets. The log does not give the old quantity |

To get the quantity of a payment or an expired hold, find its fulfilment session
ID in `Constructed checkout fulfilment entities`.

## 3. Find the changes that have no log entry

Compare each logged `X` with the expected vacancy. A difference shows that
something else changed the vacancy. The usual cause is an edit to ticket types
in the organiser hub. The browser writes these edits directly to Firestore, so
the function logs do not show them.

A difference does not prove a fault. These two causes look the same in the logs:

- An organiser changed the capacity.
- An organiser saved an old vacancy from a page that was open during sales.

## 4. Find the cause of each difference

The event document contains only the current capacity. Do not use it as proof of
the capacity at the time of a sale. The backend does not keep a capacity history,
and the cleanup job deletes most Stripe checkout sessions after 35 minutes.

1. Record the time range and the size of each difference.
2. In the Grafana browser logs, find `Event with Id '<id>' updated successfully`
   in each time range. This log gives the time of an edit, but not its values.
3. Ask the organiser which ticket edits they made in each time range.
4. If the organiser changed the capacity by the same number, the vacancy change
   is correct.
5. If the organiser did not change the capacity, examine the page for a write of
   an old vacancy.

If you cannot get this information, report the cause as not proven.
