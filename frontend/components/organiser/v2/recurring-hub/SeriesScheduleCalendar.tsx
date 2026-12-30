"use client";

import { EventId } from "@/interfaces/EventTypes";
import { RecurrenceDateKey, RecurrenceSchedule } from "@/interfaces/RecurringEventTypes";
import { dateKeyInTimeZone } from "@/services/src/recurringEvents/recurrenceDates";
import { ChevronLeftIcon, ChevronRightIcon } from "@heroicons/react/24/outline";
import Link from "next/link";
import { useEffect, useRef } from "react";
import { SeriesDateActionButton } from "./SeriesDateActionButton";
import {
  buildSeriesDateEntries,
  formatSeriesDate,
  formatSeriesTime,
  formatStartTime,
  monthGridDates,
  SeriesDateEntry,
  SeriesDateKind,
  SeriesSession,
} from "./seriesSchedule";

export type SeriesScheduleCalendarProps = {
  schedule: RecurrenceSchedule;
  sessions: SeriesSession[];
  /**
   * The month to show, formatted as YYYY-MM.
   */
  month: string;
  sessionDurationMs: number;
  now: Date;
  readOnly?: boolean;
  onPrevMonth: () => void;
  onNextMonth: () => void;
  onToday: () => void;
  onCancelDate?: (date: RecurrenceDateKey) => void;
  onUndoCancelDate?: (date: RecurrenceDateKey) => void;
  onDeleteSession?: (date: RecurrenceDateKey, eventId: EventId) => void;
  onCreateSession?: (date: RecurrenceDateKey) => void;
  creatingDate?: RecurrenceDateKey;
  createBlockedReason?: string;
  /** Replaces the status text in the row of a date. */
  rowStatus?: (entry: SeriesDateEntry) => string;
  /** Moves focus to the session link of this date. */
  focusDate?: RecurrenceDateKey;
  onDateFocused?: () => void;
};

const CREATE_BLOCKED_ID = "series-create-blocked";

export const SERIES_DATE_LABELS: Record<SeriesDateKind, string> = {
  scheduled: "Scheduled",
  notCreated: "Not created",
  created: "Session",
  cancelled: "Cancelled",
  deleted: "Session deleted",
};

const CHIP_STYLES: Record<SeriesDateKind, string> = {
  scheduled: "border border-dashed border-foreground-muted text-foreground",
  notCreated: "bg-surface-muted text-foreground-muted",
  created: "bg-foreground text-background",
  cancelled: "bg-surface text-foreground-muted line-through",
  deleted: "bg-surface text-foreground-muted line-through",
};

const FOCUS_RING =
  "focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus";

function sessionHref(eventId: EventId): string {
  return `/organiser/v2/event/${eventId}`;
}

function DateChip({ entry, date, timeZone }: { entry: SeriesDateEntry; date: RecurrenceDateKey; timeZone: string }) {
  const className = `flex min-w-0 items-center rounded-sm px-px py-0.5 text-[9px] font-medium leading-tight tracking-tight sm:px-1 sm:text-xs sm:tracking-normal ${CHIP_STYLES[entry.kind]}`;
  if (entry.kind === "created" && entry.eventId) {
    return (
      <Link
        href={sessionHref(entry.eventId)}
        target="_blank"
        rel="noopener noreferrer"
        className={`${className} ${FOCUS_RING}`}
      >
        <span className={entry.sessionDate ? "min-w-0 break-words" : "min-w-0 break-words sm:truncate"}>
          {entry.sessionDate && entry.sessionDate !== date
            ? moveLabel(entry, date)
            : entry.session
              ? formatSeriesTime(entry.session.start, timeZone)
              : SERIES_DATE_LABELS.created}
        </span>
      </Link>
    );
  }
  return (
    <span className={className}>
      <span className="min-w-0 break-words sm:truncate">{SERIES_DATE_LABELS[entry.kind]}</span>
    </span>
  );
}

function DateRow({
  entry,
  date,
  timeZone,
  readOnly,
  onCancelDate,
  onUndoCancelDate,
  onDeleteSession,
  onCreateSession,
  creating,
  busy,
  createBlocked,
  focusLink,
  onLinkFocused,
  status,
}: {
  entry: SeriesDateEntry;
  date: RecurrenceDateKey;
  timeZone: string;
  readOnly: boolean;
  onCancelDate?: (date: RecurrenceDateKey) => void;
  onUndoCancelDate?: (date: RecurrenceDateKey) => void;
  onDeleteSession?: (date: RecurrenceDateKey, eventId: EventId) => void;
  onCreateSession?: (date: RecurrenceDateKey) => void;
  creating: boolean;
  busy: boolean;
  createBlocked: boolean;
  focusLink: boolean;
  onLinkFocused?: () => void;
  status: string;
}) {
  const link = useRef<HTMLAnchorElement>(null);
  // An effect runs after the parent view takes focus on mount.
  useEffect(() => {
    if (!focusLink || !link.current) return;
    link.current.focus();
    onLinkFocused?.();
  }, [focusLink, onLinkFocused]);
  const longDate = formatSeriesDate(date, "long");
  const sessionId = entry.kind === "created" ? entry.eventId : null;
  // Cancel and undo share one button element, so that keyboard focus stays on it.
  const toggle = entry.kind === "scheduled" && onCancelDate
    ? { label: "Cancel date", ariaLabel: `Cancel ${longDate}`, onClick: () => onCancelDate(entry.date) }
    : entry.canUndoCancel && onUndoCancelDate
      ? { label: "Undo cancel", ariaLabel: `Undo cancel for ${longDate}`, onClick: () => onUndoCancelDate(entry.date) }
      : null;
  return (
    <li className="flex flex-wrap items-center gap-x-3 gap-y-2 py-3" data-date={date} data-kind={entry.kind}>
      {/* On a phone, two buttons beside the date leave too little room for it. */}
      <div className={`min-w-0 flex-1 break-words ${onCreateSession && !readOnly ? "basis-full sm:basis-0" : ""}`}>
        <p
          className={`text-sm font-semibold font-sans ${entry.kind === "created" || entry.kind === "scheduled" ? "text-foreground" : "text-foreground-muted"}`}
        >
          {longDate}
        </p>
        <p className="mt-0.5 text-xs text-foreground-muted font-sans">
          {status}
          {entry.session ? ` · ${entry.session.name} · ${formatSeriesTime(entry.session.start, timeZone)}` : null}
          {entry.sessionDate ? ` · ${moveLabel(entry, date)}` : null}
        </p>
      </div>
      {sessionId ? (
        <Link
          ref={link}
          href={sessionHref(sessionId)}
          target="_blank"
          rel="noopener noreferrer"
          className={`inline-flex min-h-9 items-center rounded-xl px-2.5 text-xs font-medium text-foreground font-sans underline underline-offset-4 ${FOCUS_RING}`}
        >
          Open session
        </Link>
      ) : null}
      {readOnly ? null : (
        <>
          {toggle ? <SeriesDateActionButton {...toggle} disabled={busy} /> : null}
          {onCreateSession ? (
            <SeriesDateActionButton
              label={creating ? "Creating…" : "Create session now"}
              ariaLabel={creating ? `Creating the session on ${longDate}` : `Create the session on ${longDate} now`}
              describedBy={createBlocked ? CREATE_BLOCKED_ID : undefined}
              disabled={busy || createBlocked}
              onClick={() => onCreateSession(entry.date)}
            />
          ) : null}
          {sessionId && onDeleteSession ? (
            <SeriesDateActionButton
              label="Delete session"
              ariaLabel={`Delete the session on ${formatSeriesDate(entry.sessionDate ?? entry.date, "long")}`}
              tone="danger"
              onClick={() => onDeleteSession(entry.date, sessionId)}
            />
          ) : null}
        </>
      )}
    </li>
  );
}

const WEEKDAY_LABELS = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"];

function moveLabel(entry: SeriesDateEntry, date: RecurrenceDateKey) {
  if (!entry.sessionDate) return "";
  return date === entry.date
    ? `Moved to ${formatSeriesDate(entry.sessionDate, "short")}`
    : `Moved from ${formatSeriesDate(entry.date, "short")}`;
}

export function SeriesScheduleCalendar({
  schedule,
  sessions,
  month,
  sessionDurationMs,
  now,
  readOnly = false,
  onPrevMonth,
  onNextMonth,
  onToday,
  onCancelDate,
  onUndoCancelDate,
  onDeleteSession,
  onCreateSession,
  creatingDate,
  createBlockedReason,
  focusDate,
  onDateFocused,
  rowStatus = (entry) => SERIES_DATE_LABELS[entry.kind],
}: SeriesScheduleCalendarProps) {
  const today = dateKeyInTimeZone(now, schedule.timeZone);
  const entries = buildSeriesDateEntries(schedule, sessions, sessionDurationMs, now);
  // A moved session can share its new day with another series date. Its original key still identifies it.
  const entriesByDate = new Map<RecurrenceDateKey, SeriesDateEntry[]>();
  for (const entry of entries) {
    for (const date of entry.sessionDate ? [entry.date, entry.sessionDate] : [entry.date]) {
      const day = entriesByDate.get(date);
      if (day) day.push(entry);
      else entriesByDate.set(date, [entry]);
    }
  }
  const gridDates = monthGridDates(month);
  const monthEntries = entries
    .map((entry) => ({
      entry,
      date: entry.sessionDate?.startsWith(`${month}-`) ? entry.sessionDate : entry.date,
    }))
    .filter(({ date }) => date.startsWith(`${month}-`))
    .sort((a, b) => a.date.localeCompare(b.date));
  const weeks = Array.from({ length: gridDates.length / 7 }, (_, week) => gridDates.slice(week * 7, week * 7 + 7));
  const title = formatSeriesDate(`${month}-01`, "month");

  return (
    <div className="space-y-4" data-tour="series-calendar">
      <div className="overflow-hidden rounded-xl border border-border bg-background">
        <div className="flex flex-wrap items-center gap-2 border-b border-border px-3 py-2.5 sm:px-4">
          <button
            type="button"
            onClick={onToday}
            className={`rounded-lg border border-border bg-background px-2.5 py-1.5 text-xs font-medium text-foreground transition-colors hover:bg-surface-hover ${FOCUS_RING}`}
          >
            Today
          </button>
          <div className="flex items-center gap-0.5">
            <button
              type="button"
              onClick={onPrevMonth}
              aria-label="Previous month"
              className={`flex h-8 w-8 items-center justify-center rounded-lg text-foreground-secondary transition-colors hover:bg-surface-hover hover:text-foreground ${FOCUS_RING}`}
            >
              <ChevronLeftIcon className="h-4 w-4 stroke-[1.5]" aria-hidden />
            </button>
            <button
              type="button"
              onClick={onNextMonth}
              aria-label="Next month"
              className={`flex h-8 w-8 items-center justify-center rounded-lg text-foreground-secondary transition-colors hover:bg-surface-hover hover:text-foreground ${FOCUS_RING}`}
            >
              <ChevronRightIcon className="h-4 w-4 stroke-[1.5]" aria-hidden />
            </button>
          </div>
          <h2
            className="flex-auto font-sans text-sm font-semibold text-foreground sm:text-base"
            aria-live="polite"
          >
            {title}
          </h2>
          <p className="basis-full text-xs text-foreground-muted font-sans sm:basis-auto">
            Starts {formatStartTime(schedule.startTime)} · {schedule.timeZone}
          </p>
        </div>

        <div role="grid" aria-label={`Series dates for ${title}`}>
          <div role="row" className="grid grid-cols-7 border-b border-border bg-surface">
            {WEEKDAY_LABELS.map((label) => (
              <div
                key={label}
                role="columnheader"
                aria-label={label}
                className="truncate px-2 py-1.5 text-xs font-medium text-foreground-muted"
              >
                <span className="hidden sm:inline">{label}</span>
                <span className="sm:hidden" aria-hidden>
                  {label.slice(0, 1)}
                </span>
              </div>
            ))}
          </div>
          {weeks.map((week) => (
            <div key={week[0]} role="row" className="grid grid-cols-7 [&>*:nth-child(7n)]:border-e-0">
              {week.map((date) => {
                const day = entriesByDate.get(date) ?? [];
                const labels = day.flatMap((entry) => [SERIES_DATE_LABELS[entry.kind], moveLabel(entry, date)]);
                const outside = !date.startsWith(`${month}-`);
                const isToday = date === today;
                return (
                  <div
                    key={date}
                    role="gridcell"
                    aria-label={[formatSeriesDate(date, "long"), ...labels].filter(Boolean).join(", ")}
                    data-date={date}
                    className={`flex min-h-[4.5rem] min-w-0 flex-col gap-1 border-b border-e border-border py-0.5 sm:min-h-[5.5rem] sm:p-1 ${
                      outside ? "bg-surface" : "bg-background"
                    } ${isToday ? "border-b-2 border-b-accent" : ""}`}
                  >
                    <span
                      aria-hidden
                      className={`ml-auto flex size-6 items-center justify-center rounded-full text-xs tabular-nums ${
                        isToday
                          ? "bg-accent font-light text-accent-contrast"
                          : outside
                            ? "text-foreground-muted"
                            : "font-medium text-foreground"
                      }`}
                    >
                      {Number(date.slice(8))}
                    </span>
                    {day.map((entry) => (
                      <DateChip key={entry.date} entry={entry} date={date} timeZone={schedule.timeZone} />
                    ))}
                  </div>
                );
              })}
            </div>
          ))}
        </div>
      </div>

      <section aria-label={`Dates in ${title}`} data-tour="series-dates">
        {createBlockedReason && !readOnly && onCreateSession && monthEntries.some(({ entry }) => entry.kind === "scheduled") ? (
          <p id={CREATE_BLOCKED_ID} className="mb-2 text-sm text-foreground-secondary font-sans">
            {createBlockedReason}
          </p>
        ) : null}
        {monthEntries.length === 0 ? (
          <p className="py-6 text-center text-sm text-foreground-muted font-sans">No series dates in {title}.</p>
        ) : (
          <ul className="divide-y divide-border border-t border-border">
            {monthEntries.map(({ entry, date }) => (
              <DateRow
                key={entry.date}
                entry={entry}
                date={date}
                timeZone={schedule.timeZone}
                readOnly={readOnly}
                onCancelDate={onCancelDate}
                onUndoCancelDate={onUndoCancelDate}
                onDeleteSession={onDeleteSession}
                onCreateSession={entry.kind === "scheduled" ? onCreateSession : undefined}
                creating={entry.date === creatingDate}
                busy={Boolean(creatingDate)}
                createBlocked={Boolean(createBlockedReason)}
                focusLink={entry.date === focusDate}
                onLinkFocused={onDateFocused}
                status={rowStatus(entry)}
              />
            ))}
          </ul>
        )}
      </section>
    </div>
  );
}
