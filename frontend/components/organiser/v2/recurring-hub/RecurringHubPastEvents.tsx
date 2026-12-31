"use client";

import { RecurrenceDateStatus, RecurrenceSchedule } from "@/interfaces/RecurringEventTypes";
import { ArrowTopRightOnSquareIcon, CalendarDaysIcon } from "@heroicons/react/24/outline";
import Link from "next/link";
import { EventHubEmpty, EventHubStage } from "@/components/organiser/v2/event-hub/EventHubStage";
import { dateKeyInTimeZone, sessionStartInstant } from "@/services/src/recurringEvents/recurrenceDates";
import { formatSeriesDate, formatSeriesTime, SeriesSession, seriesSessionHref } from "./seriesSchedule";
import { SERIES_DATE_LABELS } from "./SeriesScheduleCalendar";

export function RecurringHubPastEvents({ schedule, sessions, sessionDurationMs, onOpenRecurrence }: {
  schedule: RecurrenceSchedule;
  sessions: SeriesSession[];
  sessionDurationMs: number;
  onOpenRecurrence: () => void;
}) {
  const sessionsById = new Map(sessions.map((session) => [session.eventId, session]));
  const rows = Object.entries(schedule.dates)
    .flatMap(([date, { status, eventId }]) => {
      if (status === RecurrenceDateStatus.SCHEDULED) return [];
      const cancelled = status === RecurrenceDateStatus.CANCELLED;
      const id = cancelled ? null : eventId;
      const session = id ? sessionsById.get(id) : undefined;
      const start = session?.start ?? sessionStartInstant(date, schedule.startTime, schedule.timeZone);
      // A cancelled date that keeps its event ID had a session, which was deleted.
      const label = cancelled
        ? SERIES_DATE_LABELS[eventId ? "deleted" : "cancelled"]
        : session?.name || SERIES_DATE_LABELS.created;
      return [{ date, start, label, eventId: id }];
    })
    .sort((a, b) => a.start.getTime() - b.start.getTime());
  const now = Date.now();
  const isPast = (row: (typeof rows)[number]) => row.start.getTime() + sessionDurationMs <= now;
  const groups = [
    { title: "Upcoming", rows: rows.filter((row) => !isPast(row)) },
    { title: "Past", rows: rows.filter(isPast).reverse() },
  ].filter((group) => group.rows.length > 0);

  return (
    <EventHubStage className="space-y-6">
      {groups.length === 0 ? (
        <EventHubEmpty>There are no sessions or cancelled dates yet.</EventHubEmpty>
      ) : (
        groups.map((group) => (
          <section key={group.title} aria-label={`${group.title} sessions`}>
            <h2 className="mb-2 font-sans text-sm font-semibold text-foreground">{group.title}</h2>
            <ul className="divide-y divide-border border-t border-border">
              {group.rows.map(({ date, start, label, eventId }) => (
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
                    <p className="mt-0.5 text-xs text-foreground-muted font-sans break-words">
                      {label}
                    </p>
                  </div>
                </div>
                {eventId && (
                  <div className="flex items-center gap-2 pl-12 sm:pl-0">
                    <Link
                      href={seriesSessionHref(eventId)}
                      target="_blank"
                      rel="noopener noreferrer"
                      className="inline-flex items-center gap-1.5 rounded-xl border border-border bg-background px-2.5 py-1.5 text-xs font-medium text-foreground font-sans hover:bg-surface-hover transition-colors focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus"
                    >
                      Open session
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
              ))}
            </ul>
          </section>
        ))
      )}
      <p className="text-sm text-foreground-secondary font-sans">
        <button
          type="button"
          onClick={onOpenRecurrence}
          className="rounded-sm underline underline-offset-4 text-foreground focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus"
        >
          Recurrence
        </button>{" "}
        shows the dates that have no session yet. To add a date, use &quot;Add date&quot; there.
      </p>
    </EventHubStage>
  );
}
