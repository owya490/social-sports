import { EventId } from "@/interfaces/EventTypes";
import {
  RecurrenceDate,
  RecurrenceDateKey,
  RecurrenceDateStatus,
  RecurrenceSchedule,
} from "@/interfaces/RecurringEventTypes";
import {
  addDays,
  addMonthsClamped,
  countScheduledDates,
  createsSessionImmediately,
  dateKeyInTimeZone,
  dayOfWeek,
  MAX_SCHEDULED_DATES,
  sessionStartInstant,
} from "@/services/src/recurringEvents/recurrenceDates";

export type SeriesSession = {
  eventId: EventId;
  name: string;
  start: Date;
};

/**
 * - `scheduled`: the cron creates the session on its create date.
 * - `notCreated`: the registration deadline passed before a session was created.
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

function registrationDeadline(
  date: RecurrenceDateKey,
  schedule: RecurrenceSchedule,
  registrationDeadlineBeforeStartMs: number
): Date {
  const start = sessionStartInstant(date, schedule.startTime, schedule.timeZone);
  return new Date(start.getTime() - registrationDeadlineBeforeStartMs);
}

function seriesDateKind(
  date: RecurrenceDateKey,
  value: RecurrenceDate,
  schedule: RecurrenceSchedule,
  registrationDeadlineBeforeStartMs: number,
  now: Date
): SeriesDateKind {
  switch (value.status) {
    case RecurrenceDateStatus.CREATED:
      return "created";
    case RecurrenceDateStatus.CANCELLED:
      return value.eventId ? "deleted" : "cancelled";
    default:
      return registrationDeadline(date, schedule, registrationDeadlineBeforeStartMs).getTime() <= now.getTime()
        ? "notCreated"
        : "scheduled";
  }
}

export function buildSeriesDateEntries(
  schedule: RecurrenceSchedule,
  sessions: SeriesSession[],
  registrationDeadlineBeforeStartMs: number,
  now: Date
): SeriesDateEntry[] {
  const sessionsById = new Map(sessions.map((session) => [session.eventId, session]));
  return Object.entries(schedule.dates)
    .sort(([a], [b]) => (a < b ? -1 : a > b ? 1 : 0))
    .map(([date, value]) => {
      const kind = seriesDateKind(date, value, schedule, registrationDeadlineBeforeStartMs, now);
      const eventId = value.eventId ?? null;
      const session = kind === "created" && eventId ? (sessionsById.get(eventId) ?? null) : null;
      const sessionDate = session ? dateKeyInTimeZone(session.start, schedule.timeZone) : null;
      const canUndoCancel =
        kind === "cancelled" &&
        sessionStartInstant(date, schedule.startTime, schedule.timeZone).getTime() > now.getTime() &&
        registrationDeadline(date, schedule, registrationDeadlineBeforeStartMs).getTime() > now.getTime();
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
   * How long before its start each session closes registration, as on the series base event.
   */
  registrationDeadlineBeforeStartMs: number;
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
  registrationDeadlineBeforeStartMs,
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
        registrationDeadline: registrationDeadline(date, after, registrationDeadlineBeforeStartMs),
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
