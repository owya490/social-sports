"use client";

import { RecurrenceDateStatus, RecurrenceSchedule } from "@/interfaces/RecurringEventTypes";
import { ArrowTopRightOnSquareIcon, CalendarDaysIcon } from "@heroicons/react/24/outline";
import Link from "next/link";
import { EventHubEmpty, EventHubStage } from "@/components/organiser/v2/event-hub/EventHubStage";
import { formatSeriesDate, formatStartTime } from "./seriesSchedule";

export function RecurringHubPastEvents({ schedule }: { schedule: RecurrenceSchedule }) {
  const rows = Object.entries(schedule.dates)
    .filter(([, { status }]) => status === RecurrenceDateStatus.CREATED || status === RecurrenceDateStatus.CANCELLED)
    .sort(([a], [b]) => a.localeCompare(b));
  const startTime = formatStartTime(schedule.startTime);

  return (
    <EventHubStage>
      {rows.length === 0 ? (
        <EventHubEmpty>There are no created or cancelled dates.</EventHubEmpty>
      ) : (
        <ul className="divide-y divide-border border-t border-border">
          {rows.map(([date, entry]) => {
            const cancelled = entry.status === RecurrenceDateStatus.CANCELLED;
            const eventId = cancelled ? null : entry.eventId;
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
                      {formatSeriesDate(date, "long")} · {startTime}
                    </p>
                    <p className="mt-0.5 text-xs text-foreground-muted font-sans truncate">
                      {cancelled ? "Cancelled" : eventId}
                    </p>
                  </div>
                </div>
                {eventId && (
                  <div className="flex items-center gap-2 pl-12 sm:pl-0">
                    <Link
                      href={`/organiser/v2/event/${eventId}`}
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
