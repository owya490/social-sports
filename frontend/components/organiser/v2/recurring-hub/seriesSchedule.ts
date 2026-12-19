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
  dateKeyInTimeZone,
  dayOfWeek,
  MAX_SCHEDULED_DATES,
  opensForBookingImmediately,
  sessionStartInstant,
} from "@/services/src/recurringEvents/recurrenceDates";

export type SeriesSession = {
  eventId: EventId;
  name: string;
  start: Date;
};

/**
 * - `scheduled`: the cron creates the session on its create date.
 * - `notCreated`: a scheduled date that has passed without a session.
 * - `created`: the session exists.
 * - `cancelled`: cancelled before a session existed, so it can be undone.
 * - `deleted`: the session was deleted, which cannot be undone.
 */
export type SeriesDateKind = "scheduled" | "notCreated" | "created" | "cancelled" | "deleted";

export type SeriesDateEntry = {
  date: RecurrenceDateKey;
  kind: SeriesDateKind;
  eventId: EventId | null;
  session: SeriesSession | null;
  /**
   * Set when the organiser moved the session to another day.
   */
  sessionDate: RecurrenceDateKey | null;
};

export function seriesDateKind(
  date: RecurrenceDateKey,
  value: RecurrenceDate,
  today: RecurrenceDateKey
): SeriesDateKind {
  switch (value.status) {
    case RecurrenceDateStatus.CREATED:
      return "created";
    case RecurrenceDateStatus.CANCELLED:
      return value.eventId ? "deleted" : "cancelled";
    default:
      return date < today ? "notCreated" : "scheduled";
  }
}

export function canCancelDate(entry: SeriesDateEntry): boolean {
  return entry.kind === "scheduled";
}

export function canUndoCancel(entry: SeriesDateEntry, today: RecurrenceDateKey): boolean {
  return entry.kind === "cancelled" && entry.date >= today;
}

export function seriesToday(schedule: RecurrenceSchedule, now: Date): RecurrenceDateKey {
  return dateKeyInTimeZone(now, schedule.timeZone);
}

/**
 * The series dates in date order. "Today" is the date in the series time zone, because a date key is a date
 * in that zone.
 */
export function buildSeriesDateEntries(
  schedule: RecurrenceSchedule,
  sessions: SeriesSession[],
  now: Date
): SeriesDateEntry[] {
  const today = seriesToday(schedule, now);
  const sessionsById = new Map(sessions.map((session) => [session.eventId, session]));
  return Object.entries(schedule.dates)
    .sort(([a], [b]) => (a < b ? -1 : a > b ? 1 : 0))
    .map(([date, value]) => {
      const kind = seriesDateKind(date, value, today);
      const eventId = value.eventId ?? null;
      const session = kind === "created" && eventId ? (sessionsById.get(eventId) ?? null) : null;
      const sessionDate = session ? dateKeyInTimeZone(session.start, schedule.timeZone) : null;
      return { date, kind, eventId, session, sessionDate: sessionDate !== date ? sessionDate : null };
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

export function shiftMonth(month: string, months: number): string {
  return addMonthsClamped(`${month}-01`, months).slice(0, 7);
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

export type CreatedDateOutsidePattern = {
  date: RecurrenceDateKey;
  eventId: EventId;
};

export type SeriesScheduleDiff = {
  added: RecurrenceDateKey[];
  removed: RecurrenceDateKey[];
  /**
   * Every scheduled date that the save publishes at once, whether or not the edit added it.
   */
  opensImmediately: Set<RecurrenceDateKey>;
  createdOutsidePattern: CreatedDateOutsidePattern[];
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
  recurrenceEnabled: boolean;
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
  recurrenceEnabled,
  registrationDeadlineBeforeStartMs,
  now,
}: SeriesScheduleDiffInput): SeriesScheduleDiff {
  const keys = [...new Set([...Object.keys(before.dates), ...Object.keys(after.dates)])].sort();
  const added = keys.filter((date) => isScheduled(after.dates[date]) && !isScheduled(before.dates[date]));
  const removed = keys.filter((date) => isScheduled(before.dates[date]) && !isScheduled(after.dates[date]));

  const opensImmediately = new Set(
    keys.filter((date) => {
      if (!isScheduled(after.dates[date])) {
        return false;
      }
      const start = sessionStartInstant(date, after.startTime, after.timeZone);
      return opensForBookingImmediately({
        date,
        createDaysBefore: after.createDaysBefore,
        recurrenceEnabled,
        registrationDeadline: new Date(start.getTime() - registrationDeadlineBeforeStartMs),
        now,
      });
    })
  );

  const patternSet = patternDates ? new Set(patternDates) : null;
  const fromDate = patternFromDate ?? dateKeyInTimeZone(now, after.timeZone);
  const createdOutsidePattern = patternSet
    ? keys.flatMap((date) => {
        const value = after.dates[date];
        return value?.status === RecurrenceDateStatus.CREATED &&
          value.eventId &&
          date >= fromDate &&
          !patternSet.has(date)
          ? [{ date, eventId: value.eventId }]
          : [];
      })
    : [];

  const startTimeChanged = before.startTime !== after.startTime;
  const scheduledCount = countScheduledDates(after.dates);
  return {
    added,
    removed,
    opensImmediately,
    createdOutsidePattern,
    startTimeChanged,
    scheduledCount,
    tooManyDates: scheduledCount > MAX_SCHEDULED_DATES,
    hasChanges:
      added.length > 0 || removed.length > 0 || startTimeChanged || before.createDaysBefore !== after.createDaysBefore,
  };
}
