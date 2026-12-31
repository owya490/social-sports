"use client";

import { EventId } from "@/interfaces/EventTypes";
import { RecurrenceDateKey, RecurrenceSchedule } from "@/interfaces/RecurringEventTypes";
import { dateKeyInTimeZone } from "@/services/src/recurringEvents/recurrenceDates";
import { ArrowRightIcon, ChevronLeftIcon, ChevronRightIcon, TrashIcon, XMarkIcon } from "@heroicons/react/24/outline";
import Link from "next/link";
import { ReactNode, useCallback, useEffect, useRef, useState } from "react";
import { SeriesDateActionButton } from "./SeriesDateActionButton";
import { SeriesRescheduleForm } from "./SeriesRescheduleForm";
import {
  buildSeriesDateEntries,
  formatSeriesDate,
  formatSeriesTime,
  formatStartTime,
  monthGridDates,
  SeriesDateEntry,
  SeriesDateKind,
  SeriesSession,
  seriesSessionHref,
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
  /** Moves a Scheduled date to another day. Returns the reason when the date cannot change. */
  onMoveDate?: (date: RecurrenceDateKey, newDate: string) => string | undefined;
  /** The last day that the new date field offers. */
  latestMoveDate?: RecurrenceDateKey;
  /** What the new date field holds, or "" when it is closed. Must not change between renders. */
  onMoveDateTyped?: (newDate: string) => void;
  onDeleteSession?: (date: RecurrenceDateKey, eventId: EventId) => void;
  onCreateSession?: (date: RecurrenceDateKey) => void;
  creatingDate?: RecurrenceDateKey;
  createBlockedReason?: string;
  /** Replaces the status text in the row of a date. */
  rowStatus?: (entry: SeriesDateEntry) => string;
  /** Moves focus to the session link of this date. */
  focusDate?: RecurrenceDateKey;
  onDateFocused?: () => void;
  /** Controls between the calendar and the date list. */
  children?: ReactNode;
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
  scheduled: "text-foreground sm:border sm:border-dashed sm:border-foreground-muted",
  notCreated: "text-foreground-muted sm:bg-surface-muted",
  created: "text-foreground sm:bg-foreground sm:text-background",
  cancelled: "text-foreground-muted sm:bg-surface sm:line-through",
  deleted: "text-foreground-muted sm:bg-surface sm:line-through",
};

// A phone cell is too narrow for readable words, so it shows a shape and the legend names it.
function DateMark({ kind }: { kind: SeriesDateKind | "moved" }) {
  if (kind === "cancelled" || kind === "deleted" || kind === "moved") {
    const Icon = { cancelled: XMarkIcon, deleted: TrashIcon, moved: ArrowRightIcon }[kind];
    return <Icon className="size-3.5 shrink-0 stroke-2 text-foreground-muted sm:hidden" aria-hidden />;
  }
  const style = {
    scheduled: "border border-dashed border-foreground",
    notCreated: "bg-foreground-muted/40",
    created: "bg-foreground",
  }[kind];
  return <span className={`size-3 shrink-0 rounded-full sm:hidden ${style}`} aria-hidden />;
}

const FOCUS_RING =
  "focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus";

/** The old day of a moved session. */
function isMovedAway(entry: SeriesDateEntry, date: RecurrenceDateKey) {
  return Boolean(entry.sessionDate) && date === entry.date;
}

function DateChip({ entry, date, timeZone }: { entry: SeriesDateEntry; date: RecurrenceDateKey; timeZone: string }) {
  const className = `flex min-w-0 items-center justify-center rounded-sm py-0.5 text-xs font-medium leading-tight sm:justify-start sm:px-1 ${CHIP_STYLES[entry.kind]}`;
  if (entry.kind === "created" && entry.eventId) {
    const movedAway = isMovedAway(entry, date);
    const text = entry.sessionDate && entry.sessionDate !== date
      ? moveLabel(entry, date)
      : entry.session
        ? formatSeriesTime(entry.session.start, timeZone)
        : SERIES_DATE_LABELS.created;
    return (
      <Link
        href={seriesSessionHref(entry.eventId)}
        target="_blank"
        rel="noopener noreferrer"
        aria-label={`${text}, open the session on ${formatSeriesDate(entry.sessionDate ?? entry.date, "long")}`}
        className={`${className} min-h-6 ${FOCUS_RING}`}
      >
        <DateMark kind={movedAway ? "moved" : "created"} />
        <span className={`hidden min-w-0 break-words sm:block ${entry.sessionDate ? "" : "sm:truncate"}`}>{text}</span>
      </Link>
    );
  }
  return (
    <span className={className}>
      <DateMark kind={entry.kind} />
      <span className="hidden min-w-0 break-words sm:block sm:truncate">{SERIES_DATE_LABELS[entry.kind]}</span>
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
  reschedule,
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
  reschedule?: {
    open: boolean;
    min: RecurrenceDateKey;
    max?: RecurrenceDateKey;
    onTyped?: (newDate: string) => void;
    focusButton: boolean;
    onOpen: () => void;
    onMove: (newDate: string) => string | undefined;
    onKeep: () => void;
    onButtonFocused: () => void;
  };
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
  const moveButtonLabel = `Change date for ${longDate}`;
  const row = useRef<HTMLLIElement>(null);
  const focusMoveButton = reschedule?.focusButton;
  const onMoveButtonFocused = reschedule?.onButtonFocused;
  useEffect(() => {
    if (!focusMoveButton) return;
    const button = row.current?.querySelector<HTMLButtonElement>(`[aria-label="${moveButtonLabel}"]`);
    button?.focus();
    // Keyboard focus alone can leave the button behind the unsaved bar.
    button?.scrollIntoView({ block: "nearest" });
    onMoveButtonFocused?.();
  }, [focusMoveButton, moveButtonLabel, onMoveButtonFocused]);
  const sessionId = entry.kind === "created" ? entry.eventId : null;
  // Cancel and undo share one button element, so that keyboard focus stays on it.
  const toggle = entry.kind === "scheduled" && onCancelDate
    ? { label: "Cancel date", ariaLabel: `Cancel ${longDate}`, onClick: () => onCancelDate(entry.date) }
    : entry.canUndoCancel && onUndoCancelDate
      ? { label: "Undo cancel", ariaLabel: `Undo cancel for ${longDate}`, onClick: () => onUndoCancelDate(entry.date) }
      : null;
  return (
    <li ref={row} className="flex flex-wrap items-center gap-x-3 gap-y-2 py-3" data-date={date} data-kind={entry.kind}>
      {/* On a phone, two buttons beside the date leave too little room for it. */}
      <div className={`min-w-0 flex-1 break-words ${(onCreateSession || reschedule) && !readOnly ? "basis-full sm:basis-0" : ""}`}>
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
          href={seriesSessionHref(sessionId)}
          target="_blank"
          rel="noopener noreferrer"
          className={`inline-flex min-h-9 items-center rounded-xl px-2.5 text-xs font-medium text-foreground font-sans underline underline-offset-4 ${FOCUS_RING}`}
        >
          Open session
        </Link>
      ) : null}
      {readOnly ? null : reschedule?.open ? (
        <SeriesRescheduleForm
          date={date}
          min={reschedule.min}
          max={reschedule.max}
          disabled={busy}
          onTyped={reschedule.onTyped}
          onMove={reschedule.onMove}
          onKeep={reschedule.onKeep}
        />
      ) : (
        <>
          {toggle ? <SeriesDateActionButton {...toggle} disabled={busy} /> : null}
          {reschedule ? (
            <SeriesDateActionButton label="Change date" ariaLabel={moveButtonLabel} disabled={busy} onClick={reschedule.onOpen} />
          ) : null}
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
  onMoveDate,
  latestMoveDate,
  onMoveDateTyped,
  onDeleteSession,
  onCreateSession,
  creatingDate,
  createBlockedReason,
  focusDate,
  onDateFocused,
  rowStatus = (entry) => SERIES_DATE_LABELS[entry.kind],
  children,
}: SeriesScheduleCalendarProps) {
  const today = dateKeyInTimeZone(now, schedule.timeZone);
  const [movingDate, setMovingDate] = useState<RecurrenceDateKey>();
  // The date whose "Change date" button takes focus next.
  const [refocusDate, setRefocusDate] = useState<RecurrenceDateKey>();
  const clearRefocus = useCallback(() => setRefocusDate(undefined), []);
  function rescheduleRow(date: RecurrenceDateKey) {
    if (!onMoveDate) return;
    return {
      open: movingDate === date,
      min: today,
      max: latestMoveDate,
      onTyped: onMoveDateTyped,
      focusButton: refocusDate === date,
      onButtonFocused: clearRefocus,
      onOpen: () => setMovingDate(date),
      onKeep: () => {
        setMovingDate(undefined);
        setRefocusDate(date);
      },
      onMove: (newDate: string) => {
        const refusal = onMoveDate(date, newDate);
        if (refusal === undefined) {
          setMovingDate(undefined);
          setRefocusDate(newDate);
        }
        return refusal;
      },
    };
  }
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
  const legendKinds = (Object.keys(SERIES_DATE_LABELS) as SeriesDateKind[]).filter((kind) =>
    gridDates.some((date) => entriesByDate.get(date)?.some((entry) => entry.kind === kind))
  );
  const hasMovedAway = gridDates.some((date) => entriesByDate.get(date)?.some((entry) => isMovedAway(entry, date)));
  const monthEntries = entries
    .map((entry) => ({
      entry,
      date: entry.sessionDate?.startsWith(`${month}-`) ? entry.sessionDate : entry.date,
    }))
    .filter(({ date }) => date.startsWith(`${month}-`))
    .sort((a, b) => a.date.localeCompare(b.date));
  const weeks = Array.from({ length: gridDates.length / 7 }, (_, week) => gridDates.slice(week * 7, week * 7 + 7));
  const title = formatSeriesDate(`${month}-01`, "month");
  // An open field whose row left the list must not open again when the row returns.
  if (movingDate && !monthEntries.some(({ entry }) => entry.date === movingDate && entry.kind === "scheduled")) {
    setMovingDate(undefined);
  }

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
        {legendKinds.length > 0 ? (
          <ul className="flex flex-wrap gap-x-4 gap-y-1 px-3 py-2 text-xs text-foreground-secondary font-sans sm:hidden">
            {legendKinds.map((kind) => (
              <li key={kind} className="flex items-center gap-1.5">
                <DateMark kind={kind} />
                {SERIES_DATE_LABELS[kind]}
              </li>
            ))}
            {hasMovedAway ? (
              <li className="flex items-center gap-1.5">
                <DateMark kind="moved" />
                Moved
              </li>
            ) : null}
          </ul>
        ) : null}
      </div>

      {children}

      <section aria-label={`Dates in ${title}`} data-tour="series-dates" data-shifts-rows>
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
                reschedule={entry.kind === "scheduled" ? rescheduleRow(entry.date) : undefined}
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
