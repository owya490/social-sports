import { EventId } from "@/interfaces/EventTypes";
import {
  Frequency,
  RecurrenceDate,
  RecurrenceDateKey,
  RecurrenceDateStatus,
  RecurrencePattern,
  RecurrenceSchedule,
  ReservedSlot,
} from "@/interfaces/RecurringEventTypes";
import {
  addDays,
  addMonthsClamped,
  countScheduledDates,
  createDate,
  createsSessionImmediately,
  dateKeyInTimeZone,
  dayOfWeek,
  DUE_RULE_TIME_ZONE,
  dueRuleToday,
  generatePatternDates,
  MAX_SCHEDULED_DATES,
  replaceScheduledDatesFromPattern,
  sessionStartInstant,
} from "@/services/src/recurringEvents/recurrenceDates";

export type SeriesSession = {
  eventId: EventId;
  name: string;
  start: Date;
};

/**
 * - `scheduled`: the cron creates the session on its create date.
 * - `notCreated`: the session ended before the cron could create it.
 * - `created`: the session exists.
 * - `cancelled`: cancelled before a session existed.
 * - `deleted`: the session was deleted, which cannot be undone.
 */
export type SeriesDateKind = "scheduled" | "notCreated" | "created" | "cancelled" | "deleted";

export type SeriesDateEntry = {
  date: RecurrenceDateKey;
  kind: SeriesDateKind;
  eventId: EventId | null;
  session: SeriesSession | null;
  canUndoCancel: boolean;
  /**
   * Set when the organiser moved the session to another day.
   */
  sessionDate: RecurrenceDateKey | null;
};

function sessionEnd(
  date: RecurrenceDateKey,
  schedule: RecurrenceSchedule,
  sessionDurationMs: number
): Date {
  const start = sessionStartInstant(date, schedule.startTime, schedule.timeZone);
  return new Date(start.getTime() + sessionDurationMs);
}

function seriesDateKind(
  date: RecurrenceDateKey,
  value: RecurrenceDate,
  schedule: RecurrenceSchedule,
  sessionDurationMs: number,
  now: Date
): SeriesDateKind {
  switch (value.status) {
    case RecurrenceDateStatus.CREATED:
      return "created";
    case RecurrenceDateStatus.CANCELLED:
      return value.eventId ? "deleted" : "cancelled";
    default:
      return sessionEnd(date, schedule, sessionDurationMs).getTime() <= now.getTime()
        ? "notCreated"
        : "scheduled";
  }
}

export function buildSeriesDateEntries(
  schedule: RecurrenceSchedule,
  sessions: SeriesSession[],
  sessionDurationMs: number,
  now: Date
): SeriesDateEntry[] {
  const sessionsById = new Map(sessions.map((session) => [session.eventId, session]));
  return Object.entries(schedule.dates)
    .sort(([a], [b]) => (a < b ? -1 : a > b ? 1 : 0))
    .map(([date, value]) => {
      const kind = seriesDateKind(date, value, schedule, sessionDurationMs, now);
      const eventId = value.eventId ?? null;
      const session = kind === "created" && eventId ? (sessionsById.get(eventId) ?? null) : null;
      const sessionDate = session ? dateKeyInTimeZone(session.start, schedule.timeZone) : null;
      const canUndoCancel =
        kind === "cancelled" &&
        date >= dateKeyInTimeZone(now, schedule.timeZone) &&
        sessionEnd(date, schedule, sessionDurationMs).getTime() > now.getTime();
      return { date, kind, eventId, session, sessionDate: sessionDate !== date ? sessionDate : null, canUndoCancel };
    });
}

/**
 * The dates of the weeks that cover `month` (YYYY-MM), from Monday to Sunday.
 */
export function monthGridDates(month: string): RecurrenceDateKey[] {
  const first = `${month}-01`;
  const nextMonthFirst = addMonthsClamped(first, 1);
  const dates: RecurrenceDateKey[] = [];
  for (
    let date = addDays(first, -((dayOfWeek(first) + 6) % 7));
    date < nextMonthFirst || dates.length % 7 !== 0;
    date = addDays(date, 1)
  ) {
    dates.push(date);
  }
  return dates;
}

const DATE_FORMATS = {
  short: { weekday: "short", day: "numeric", month: "short" },
  long: { weekday: "long", day: "numeric", month: "long", year: "numeric" },
  month: { month: "long", year: "numeric" },
} satisfies Record<string, Intl.DateTimeFormatOptions>;

/**
 * Formats a date key as a calendar date. It formats in UTC because the key already names the local date.
 */
export function formatSeriesDate(date: RecurrenceDateKey, style: keyof typeof DATE_FORMATS): string {
  const [year, month, day] = date.split("-").map(Number);
  const instant = new Date(0);
  instant.setUTCFullYear(year, month - 1, day);
  // Joining the parts keeps one format ("Mon 22 Feb") whatever punctuation the ICU version adds.
  return new Intl.DateTimeFormat("en-AU", { ...DATE_FORMATS[style], timeZone: "UTC" })
    .formatToParts(instant)
    .filter((part) => part.type !== "literal")
    .map((part) => part.value)
    .join(" ");
}

export function formatSeriesTime(instant: Date, timeZone: string): string {
  return new Intl.DateTimeFormat("en-AU", { hour: "numeric", minute: "2-digit", timeZone }).format(instant);
}

export function formatStartTime(startTime: string): string {
  const [hour, minute] = startTime.split(":").map(Number);
  const instant = new Date(Date.UTC(2000, 0, 1, hour, minute));
  return formatSeriesTime(instant, "UTC");
}

type PublishedSessionDate = {
  date: RecurrenceDateKey;
  eventId: EventId;
  sessionDate: RecurrenceDateKey;
};

function editableValues({ dates, startTime, createDaysBefore, reservedSlots, lastPattern }: RecurrenceSchedule) {
  return JSON.stringify([
    Object.keys(dates).sort().map((date) => [date, dates[date].status, dates[date].eventId ?? null]),
    // A saved time can have seconds, which the time input drops.
    startTime.slice(0, 5),
    String(createDaysBefore),
    (reservedSlots ?? []).map(({ email, name, slots }) => [email, name, String(slots)]),
    lastPattern ? [lastPattern.frequency, lastPattern.startDate, lastPattern.endDate] : null,
  ]);
}

/** True when the organiser's edits leave every value as it was saved. */
export function isSameSchedule(saved: RecurrenceSchedule, draft: RecurrenceSchedule): boolean {
  return editableValues(saved) === editableValues(draft);
}

/**
 * The dates of the saved pattern from `fromDate`. Undefined when they cannot tell hand changes from pattern
 * dates: without a pattern, and for a monthly pattern near a month end. There, a series that was converted from the
 * old format has other days than its pattern. Each other series has the exact pattern.
 */
export function savedPatternDates(
  pattern: RecurrencePattern | null | undefined,
  fromDate: RecurrenceDateKey
): RecurrenceDateKey[] | undefined {
  if (!pattern) return;
  const day = Number(pattern.startDate.slice(8));
  if (pattern.frequency === Frequency.MONTHLY && (day === 1 || day > 27)) return;
  try {
    return generatePatternDates(pattern, { fromDate });
  } catch {
    return;
  }
}

/** The dates of a draft after the organiser applies a new pattern, without a loss of hand changes. */
export function datesAfterPatternUpdate({ saved, draft, patternDates, previousDates, chosen, removed, canSchedule, today }: {
  saved: RecurrenceSchedule["dates"];
  draft: RecurrenceSchedule["dates"];
  /** The dates of the new pattern. */
  patternDates: RecurrenceDateKey[];
  /** The dates of the saved pattern, when known. */
  previousDates: RecurrenceDateKey[] | undefined;
  /** Dates that the organiser added or restored in this draft. */
  chosen: RecurrenceDateKey[];
  /** New dates that the organiser removed in this draft. */
  removed: RecurrenceDateKey[];
  canSchedule: (date: RecurrenceDateKey) => boolean;
  today: RecurrenceDateKey;
}) {
  const scheduled = Object.keys(draft).filter((date) => date >= today && isScheduled(draft[date])).sort();
  const byHand = previousDates
    ? scheduled.filter((date) => chosen.includes(date) || (isScheduled(saved[date]) && !previousDates.includes(date)))
    : [];
  const fromPattern = patternDates.filter((date) => {
    if (isScheduled(saved[date])) return true;
    // A date of the saved pattern with no entry is one that the organiser left out.
    if (!saved[date] && previousDates?.includes(date)) return false;
    return !removed.includes(date) && canSchedule(date);
  });
  const dates = replaceScheduledDatesFromPattern(draft, [...fromPattern, ...byHand], today);
  return {
    dates,
    kept: byHand.filter((date) => !patternDates.includes(date)),
    leftOut: patternDates.filter((date) => !saved[date] && previousDates?.includes(date) &&
      !isScheduled(dates[date]) && canSchedule(date)),
    lost: previousDates ? [] : scheduled.filter((date) => !isScheduled(dates[date])),
  };
}

/** True when a session of the series, for example one that was moved, starts at this instant. */
export function sessionStartsAt(
  dates: RecurrenceSchedule["dates"],
  sessionStarts: ReadonlyMap<EventId, Date>,
  startMs: number
): boolean {
  return Object.values(dates).some(({ eventId }) => eventId && sessionStarts.get(eventId)?.getTime() === startMs);
}

export type SeriesScheduleDiff = {
  added: RecurrenceDateKey[];
  removed: RecurrenceDateKey[];
  /**
   * Includes existing dates because a lead-time change can make them due.
   */
  createdImmediately: Set<RecurrenceDateKey>;
  createdOutsidePattern: PublishedSessionDate[];
  createdCollisions: PublishedSessionDate[];
  startTimeChanged: boolean;
  scheduledCount: number;
  tooManyDates: boolean;
  hasChanges: boolean;
};

export type SeriesScheduleDiffInput = {
  before: RecurrenceSchedule;
  after: RecurrenceSchedule;
  /**
   * The dates of the new pattern, when the organiser changed it. Created dates on or after `patternFromDate`
   * that are not in this list no longer fit the pattern.
   */
  patternDates?: RecurrenceDateKey[];
  patternFromDate?: RecurrenceDateKey;
  sessionStarts?: ReadonlyMap<EventId, Date>;
  recurrenceEnabled: boolean;
  seriesActive: boolean;
  /**
   * Each session has the same duration as the base event.
   */
  sessionDurationMs: number;
  now: Date;
};

function isScheduled(value: RecurrenceDate | undefined): boolean {
  return value?.status === RecurrenceDateStatus.SCHEDULED;
}

export function diffSeriesSchedule({
  before,
  after,
  patternDates,
  patternFromDate,
  sessionStarts,
  recurrenceEnabled,
  seriesActive,
  sessionDurationMs,
  now,
}: SeriesScheduleDiffInput): SeriesScheduleDiff {
  const keys = [...new Set([...Object.keys(before.dates), ...Object.keys(after.dates)])].sort();
  const added = keys.filter((date) => isScheduled(after.dates[date]) && !isScheduled(before.dates[date]));
  const removed = keys.filter((date) => isScheduled(before.dates[date]) && !isScheduled(after.dates[date]));

  const generationWillRun = recurrenceEnabled && (seriesActive || added.length > 0);
  const createdImmediately = new Set(
    keys.filter((date) => {
      if (!isScheduled(after.dates[date])) {
        return false;
      }
      return createsSessionImmediately({
        date,
        createDaysBefore: after.createDaysBefore,
        recurrenceEnabled: generationWillRun,
        sessionEnd: sessionEnd(date, after, sessionDurationMs),
        now,
      });
    })
  );

  const patternSet = patternDates ? new Set(patternDates) : null;
  const fromDate = patternFromDate ?? dateKeyInTimeZone(now, after.timeZone);
  const createdOutsidePattern: PublishedSessionDate[] = [];
  const createdCollisions: PublishedSessionDate[] = [];
  for (const date of keys) {
    const value = after.dates[date];
    if (value?.status !== RecurrenceDateStatus.CREATED || !value.eventId) continue;
    const start = sessionStarts?.get(value.eventId);
    const sessionDate = start ? dateKeyInTimeZone(start, after.timeZone) : date;
    const session = { date, eventId: value.eventId, sessionDate };
    if (start && sessionDate !== date && isScheduled(after.dates[sessionDate]) &&
      start.getTime() === sessionStartInstant(sessionDate, after.startTime, after.timeZone).getTime()) {
      createdCollisions.push(session);
    } else if (patternSet && sessionDate >= fromDate && !patternSet.has(sessionDate)) {
      createdOutsidePattern.push(session);
    }
  }

  const startTimeChanged = before.startTime !== after.startTime;
  const scheduledCount = countScheduledDates(after.dates);
  return {
    added,
    removed,
    createdImmediately,
    createdOutsidePattern,
    createdCollisions,
    startTimeChanged,
    scheduledCount,
    tooManyDates: scheduledCount > MAX_SCHEDULED_DATES && scheduledCount > countScheduledDates(before.dates),
    hasChanges:
      added.length > 0 ||
      removed.length > 0 ||
      createdImmediately.size > 0 ||
      startTimeChanged ||
      before.createDaysBefore !== after.createDaysBefore,
  };
}

/** The session hub cannot tell that a session is part of a series, so links from the series say so. */
export function seriesSessionHref(eventId: EventId): string {
  return `/organiser/v2/event/${eventId}?series=1`;
}

export type NewSessionBooking = "closed" | "paused" | "paymentsOff" | "mayBeFull" | "open";

/** What people can do with a session that is created now. */
export function newSessionBooking({ startMs, deadlineBeforeStartMs, nowMs, paused, acceptsBookings, soldOut, reservedSlots }: {
  startMs: number;
  deadlineBeforeStartMs: number;
  nowMs: number;
  paused: boolean;
  acceptsBookings: boolean;
  soldOut: boolean;
  reservedSlots?: ReservedSlot[];
}): NewSessionBooking {
  if (startMs - deadlineBeforeStartMs <= nowMs) return "closed";
  if (paused) return "paused";
  if (!acceptsBookings) return "paymentsOff";
  // Reservations can fill the session before it opens. The schedule has no ticket inventory.
  return soldOut || reservedSlots?.length ? "mayBeFull" : "open";
}

/** When people can book a scheduled date. The nightly job creates its session at 00:00 Sydney time. */
export function scheduledDateNote({ date, schedule, willOpen, unsaved, now, ...booking }: {
  date: RecurrenceDateKey;
  schedule: RecurrenceSchedule;
  willOpen: boolean;
  unsaved: boolean;
  now: Date;
  deadlineBeforeStartMs: number;
  paused: boolean;
  acceptsBookings: boolean;
  soldOut: boolean;
}): string {
  // "Open" means that people can book.
  if (!willOpen) return `Will not ${booking.paused || !booking.acceptsBookings ? "be created" : "open"} automatically`;
  const { createDaysBefore } = schedule;
  // The field accepts any typed number, and a very large one has no date.
  if (!Number.isInteger(createDaysBefore) || createDaysBefore < 0 || createDaysBefore > 365) return "";
  const opens = createDate(date, createDaysBefore);
  const due = opens <= dueRuleToday(now);
  // A save creates the sessions that are due. Without one, the reason for the delay is unknown here.
  if (due && !unsaved) return "Not created yet";
  const jobStart = sessionStartInstant(opens, "00:00", DUE_RULE_TIME_ZONE);
  const when = due ? "when you save" : formatSeriesDate(dateKeyInTimeZone(jobStart, schedule.timeZone), "short");
  return {
    open: `Bookings open ${when}`,
    mayBeFull: `Session will be created ${when}`,
    paused: `Session will be created ${when}, with bookings paused`,
    paymentsOff: `Session will be created ${when}. Bookings are off for this series`,
    closed: `Session will be created ${when}, after registration closes`,
  }[newSessionBooking({
    ...booking,
    startMs: sessionStartInstant(date, schedule.startTime, schedule.timeZone).getTime(),
    nowMs: due ? now.getTime() : jobStart.getTime(),
    reservedSlots: schedule.reservedSlots,
  })];
}
