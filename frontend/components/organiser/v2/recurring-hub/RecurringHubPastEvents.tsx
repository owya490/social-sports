"use client";

import { RecurrenceDateStatus, RecurrenceSchedule } from "@/interfaces/RecurringEventTypes";
import { EventId } from "@/interfaces/EventTypes";
import { ArrowTopRightOnSquareIcon, CalendarDaysIcon } from "@heroicons/react/24/outline";
import Link from "next/link";
import { EventHubEmpty, EventHubStage } from "@/components/organiser/v2/event-hub/EventHubStage";
import { dateKeyInTimeZone, sessionStartInstant } from "@/services/src/recurringEvents/recurrenceDates";
import { formatSeriesDate, formatSeriesTime } from "./seriesSchedule";
import { SERIES_DATE_LABELS } from "./SeriesScheduleCalendar";

export function RecurringHubPastEvents({ schedule, sessionStarts }: {
  schedule: RecurrenceSchedule;
  sessionStarts?: ReadonlyMap<EventId, Date>;
}) {
  const rows = Object.entries(schedule.dates)
    .flatMap(([date, { status, eventId }]) => {
      if (status === RecurrenceDateStatus.SCHEDULED) return [];
      const cancelled = status === RecurrenceDateStatus.CANCELLED;
      const id = cancelled ? null : eventId;
      const start = (id && sessionStarts?.get(id)) ?? sessionStartInstant(date, schedule.startTime, schedule.timeZone);
      // A cancelled date that keeps its event ID had a session, which was deleted.
      const label = cancelled ? SERIES_DATE_LABELS[eventId ? "deleted" : "cancelled"] : eventId;
      return [{ date, start, label, eventId: id }];
    })
    .sort((a, b) => a.start.getTime() - b.start.getTime());

  return (
    <EventHubStage>
      {rows.length === 0 ? (
        <EventHubEmpty>There are no created or cancelled dates.</EventHubEmpty>
      ) : (
        <ul className="divide-y divide-border border-t border-border">
          {rows.map(({ date, start, label, eventId }) => {
            return (
              <li key={date} className="flex flex-col sm:flex-row sm:items-center gap-2 sm:gap-4 py-3.5">
                <div className="flex min-w-0 flex-1 items-start gap-3">
                  <span
                    className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl border border-border bg-background text-foreground-muted"
                    aria-hidden
                  >
                    <CalendarDaysIcon className="h-5 w-5" />
                  </span>
                  <div className="min-w-0">
                    <p className="text-sm font-semibold text-foreground font-sans">
                      {formatSeriesDate(dateKeyInTimeZone(start, schedule.timeZone), "long")} · {formatSeriesTime(start, schedule.timeZone)}
                    </p>
                    <p className="mt-0.5 text-xs text-foreground-muted font-sans truncate">
                      {label}
                    </p>
                  </div>
                </div>
                {eventId && (
                  <div className="flex items-center gap-2 pl-12 sm:pl-0">
                    <Link
                      href={`/organiser/v2/event/${eventId}`}
                      target="_blank"
                      rel="noopener noreferrer"
                      className="inline-flex items-center gap-1.5 rounded-xl border border-border bg-background px-2.5 py-1.5 text-xs font-medium text-foreground font-sans hover:bg-surface-hover transition-colors focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus"
                    >
                      Organiser
                    </Link>
                    <a
                      href={`/event/${eventId}`}
                      target="_blank"
                      rel="noopener noreferrer"
                      className="inline-flex items-center gap-1 rounded-xl px-2.5 py-1.5 text-xs font-medium text-foreground-muted font-sans hover:text-foreground transition-colors focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus"
                    >
                      Event page
                      <ArrowTopRightOnSquareIcon className="h-3.5 w-3.5" aria-hidden />
                    </a>
                  </div>
                )}
              </li>
            );
          })}
        </ul>
      )}
    </EventHubStage>
  );
}
