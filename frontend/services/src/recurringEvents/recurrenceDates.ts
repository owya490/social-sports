import {
  Frequency,
  RecurrenceDate,
  RecurrenceDateKey,
  RecurrenceDateStatus,
  RecurrencePattern,
  SeriesDateChanges,
} from "@/interfaces/RecurringEventTypes";

// Date keys are calendar dates with no time zone. All arithmetic here runs on UTC calendar fields, so the
// browser time zone never changes a result. A time zone is used only to read a local date and to turn a
// date and start time into an instant.

export const MAX_SCHEDULED_DATES = 99;

/**
 * Reject oversized patterns so a partial pattern cannot replace scheduled dates.
 */
export const MAX_PATTERN_DATES = 1000;

/**
 * The cron runs at 00:00 Sydney time and takes the Sydney date as today for every series, so a label that
 * predicts what a save or the cron does must use the same day.
 */
export const DUE_RULE_TIME_ZONE = "Australia/Sydney";

const DATE_KEY_PATTERN = /^(\d{4})-(\d{2})-(\d{2})$/;
const START_TIME_PATTERN = /^([01]\d|2[0-3]):([0-5]\d)(?::([0-5]\d))?$/;
const DAY_MS = 24 * 60 * 60 * 1000;

type CalendarDate = { year: number; month: number; day: number };

function daysInMonth(year: number, month: number): number {
  const d = new Date(0);
  d.setUTCFullYear(year, month, 0);
  return d.getUTCDate();
}

function toUtcMs({ year, month, day }: CalendarDate): number {
  const date = new Date(0);
  date.setUTCFullYear(year, month - 1, day);
  return date.getTime();
}

function fromUtcMs(ms: number): CalendarDate {
  const date = new Date(ms);
  return { year: date.getUTCFullYear(), month: date.getUTCMonth() + 1, day: date.getUTCDate() };
}

function shiftDays(date: CalendarDate, days: number): CalendarDate {
  return fromUtcMs(toUtcMs(date) + days * DAY_MS);
}

function shiftMonths({ year, month, day }: CalendarDate, months: number): CalendarDate {
  const monthIndex = year * 12 + (month - 1) + months;
  const targetYear = Math.floor(monthIndex / 12);
  const targetMonth = monthIndex - targetYear * 12 + 1;
  return { year: targetYear, month: targetMonth, day: Math.min(day, daysInMonth(targetYear, targetMonth)) };
}

function formatDateKey({ year, month, day }: CalendarDate): RecurrenceDateKey {
  if (!Number.isInteger(year) || year < 1 || year > 9999) {
    throw new RangeError(`Date is outside the years 0001 to 9999: ${year}-${month}-${day}`);
  }
  return `${String(year).padStart(4, "0")}-${String(month).padStart(2, "0")}-${String(day).padStart(2, "0")}`;
}

function parseDateKey(key: RecurrenceDateKey): CalendarDate {
  const match = DATE_KEY_PATTERN.exec(key);
  if (!match) {
    throw new Error(`Invalid date key: ${key}`);
  }
  const date = { year: Number(match[1]), month: Number(match[2]), day: Number(match[3]) };
  if (
    date.year < 1 ||
    date.month < 1 ||
    date.month > 12 ||
    date.day < 1 ||
    date.day > daysInMonth(date.year, date.month)
  ) {
    throw new Error(`Invalid date key: ${key}`);
  }
  return date;
}

function parseStartTime(startTime: string): { hour: number; minute: number; second: number } {
  const match = START_TIME_PATTERN.exec(startTime);
  if (!match) {
    throw new Error(`Invalid start time: ${startTime}`);
  }
  return { hour: Number(match[1]), minute: Number(match[2]), second: Number(match[3] ?? 0) };
}

function requireInteger(value: number, name: string): void {
  if (!Number.isInteger(value)) {
    throw new Error(`${name} must be a whole number: ${value}`);
  }
}

export function addDays(key: RecurrenceDateKey, days: number): RecurrenceDateKey {
  requireInteger(days, "days");
  return formatDateKey(shiftDays(parseDateKey(key), days));
}

/**
 * Adds whole months and keeps the day of the month. When the target month is shorter, the date moves to
 * that month's last day: 31 January plus one month is 28 February, or 29 February in a leap year. This
 * matches `java.time.LocalDate.plusMonths`.
 */
export function addMonthsClamped(key: RecurrenceDateKey, months: number): RecurrenceDateKey {
  requireInteger(months, "months");
  return formatDateKey(shiftMonths(parseDateKey(key), months));
}

/**
 * 0 is Sunday, as in `Date.getDay`.
 */
export function dayOfWeek(key: RecurrenceDateKey): number {
  return new Date(toUtcMs(parseDateKey(key))).getUTCDay();
}

/**
 * The pattern dates from the pattern start (or `fromDate`, if later) to the pattern end, both included. Each
 * monthly date counts whole months from the pattern start, so a series on the 31st returns to the 31st after
 * a shorter month. Check the scheduled count after the merge, because created and cancelled dates can take
 * some pattern dates.
 *
 * @throws {RangeError} If the returned range would contain more than {@link MAX_PATTERN_DATES} dates.
 */
export function generatePatternDates(
  { frequency, startDate, endDate }: RecurrencePattern,
  { fromDate = startDate }: { fromDate?: RecurrenceDateKey } = {}
): RecurrenceDateKey[] {
  const start = parseDateKey(startDate);
  const endMs = toUtcMs(parseDateKey(endDate));
  const fromMs = toUtcMs(parseDateKey(fromDate));
  const dates: RecurrenceDateKey[] = [];
  for (let index = 0; ; index++) {
    const date = nthPatternDate(frequency, start, index);
    const dateMs = toUtcMs(date);
    if (dateMs > endMs) {
      break;
    }
    if (dateMs >= fromMs) {
      if (dates.length === MAX_PATTERN_DATES) {
        throw new RangeError(`A pattern cannot have more than ${MAX_PATTERN_DATES} dates from ${fromDate}`);
      }
      dates.push(formatDateKey(date));
    }
  }
  return dates;
}

/**
 * The pattern of a new series: the first session on `startDate`, then `recurrenceAmount` more.
 */
export function newSeriesPattern(
  frequency: Frequency,
  startDate: RecurrenceDateKey,
  recurrenceAmount: number
): RecurrencePattern {
  requireInteger(recurrenceAmount, "recurrenceAmount");
  return { frequency, startDate, endDate: formatDateKey(nthPatternDate(frequency, parseDateKey(startDate), recurrenceAmount)) };
}

/**
 * The dates of a new series, in date order.
 */
export function newSeriesDates(pattern: RecurrencePattern, changes?: SeriesDateChanges): RecurrenceDateKey[] {
  const dates = generatePatternDates(pattern);
  if (!changes) return dates;
  return [...dates.filter((date) => !changes.removed.includes(date)), ...changes.added].sort();
}

function dateChangesOrNone(added: RecurrenceDateKey[], removed: RecurrenceDateKey[]): SeriesDateChanges | undefined {
  return added.length || removed.length ? { added, removed } : undefined;
}

export function removeSeriesDate(changes: SeriesDateChanges | undefined, date: RecurrenceDateKey) {
  const { added = [], removed = [] } = changes ?? {};
  return added.includes(date)
    ? dateChangesOrNone(added.filter((key) => key !== date), removed)
    : dateChangesOrNone(added, [...removed, date]);
}

export function addSeriesDate(changes: SeriesDateChanges | undefined, date: RecurrenceDateKey) {
  const { added = [], removed = [] } = changes ?? {};
  return removed.includes(date)
    ? dateChangesOrNone(added, removed.filter((key) => key !== date))
    : dateChangesOrNone([...added, date], removed);
}

/**
 * With dates both removed and added, the frequency no longer describes the series.
 */
export function isCustomSeries(changes?: SeriesDateChanges): boolean {
  return Boolean(changes?.added.length && changes.removed.length);
}

function nthPatternDate(frequency: Frequency, start: CalendarDate, index: number): CalendarDate {
  switch (frequency) {
    case Frequency.WEEKLY:
      return shiftDays(start, 7 * index);
    case Frequency.FORTNIGHTLY:
      return shiftDays(start, 14 * index);
    case Frequency.MONTHLY:
      return shiftMonths(start, index);
    default:
      throw new Error(`Unknown frequency: ${frequency}`);
  }
}

/**
 * Applies a new pattern from `fromDate` onwards. Created and cancelled dates stay as they are, and
 * scheduled dates before `fromDate` stay. Scheduled dates on or after `fromDate` are replaced by the pattern
 * dates on or after `fromDate`. A pattern date that is already created or cancelled keeps its status.
 * The server rejects new dates in the past, so `fromDate` must not be earlier than today.
 */
export function replaceScheduledDatesFromPattern(
  dates: Record<RecurrenceDateKey, RecurrenceDate>,
  patternDates: RecurrenceDateKey[],
  fromDate: RecurrenceDateKey
): Record<RecurrenceDateKey, RecurrenceDate> {
  parseDateKey(fromDate);
  const result: Record<RecurrenceDateKey, RecurrenceDate> = {};
  for (const [key, date] of Object.entries(dates)) {
    if (date.status !== RecurrenceDateStatus.SCHEDULED || key < fromDate) {
      result[key] = date;
    }
  }
  for (const key of patternDates) {
    parseDateKey(key);
    if (key >= fromDate && !(key in result)) {
      result[key] = { status: RecurrenceDateStatus.SCHEDULED, eventId: null };
    }
  }
  return result;
}

export function countScheduledDates(dates: Record<RecurrenceDateKey, RecurrenceDate>): number {
  return Object.values(dates).filter((date) => date.status === RecurrenceDateStatus.SCHEDULED).length;
}

/**
 * The date the cron creates the session for `date`.
 */
export function createDate(date: RecurrenceDateKey, createDaysBefore: number): RecurrenceDateKey {
  requireInteger(createDaysBefore, "createDaysBefore");
  if (createDaysBefore < 0) {
    throw new Error(`createDaysBefore must not be negative: ${createDaysBefore}`);
  }
  return addDays(date, -createDaysBefore);
}

/**
 * Use the cron's due rule so the save preview shows when a session will be created.
 * The UI uses the separate paused flag for the booking label.
 */
export function createsSessionImmediately({
  date,
  createDaysBefore,
  recurrenceEnabled,
  sessionEnd,
  now,
}: {
  date: RecurrenceDateKey;
  createDaysBefore: number;
  recurrenceEnabled: boolean;
  sessionEnd: Date;
  now: Date;
}): boolean {
  return (
    recurrenceEnabled &&
    createDate(date, createDaysBefore) <= dueRuleToday(now) &&
    sessionEnd.getTime() > now.getTime()
  );
}

const zonedPartsFormatters = new Map<string, Intl.DateTimeFormat>();

function zonedPartsFormatter(timeZone: string): Intl.DateTimeFormat {
  if (!timeZone) {
    // Intl falls back to the browser zone for an undefined zone, which would hide a series with no zone.
    throw new RangeError("A time zone is required");
  }
  let formatter = zonedPartsFormatters.get(timeZone);
  if (!formatter) {
    formatter = new Intl.DateTimeFormat("en-US", {
      timeZone,
      hourCycle: "h23",
      year: "numeric",
      month: "2-digit",
      day: "2-digit",
      hour: "2-digit",
      minute: "2-digit",
      second: "2-digit",
    });
    zonedPartsFormatters.set(timeZone, formatter);
  }
  return formatter;
}

/**
 * The wall-clock fields of `instantMs` in `timeZone`, read back as if they were UTC.
 */
function wallClockMs(instantMs: number, timeZone: string): number {
  const fields: Record<string, number> = {};
  for (const part of zonedPartsFormatter(timeZone).formatToParts(new Date(instantMs))) {
    if (part.type !== "literal") {
      fields[part.type] = Number(part.value);
    }
  }
  const date = new Date(0);
  date.setUTCFullYear(fields.year, fields.month - 1, fields.day);
  date.setUTCHours(fields.hour % 24, fields.minute, fields.second);
  return date.getTime();
}

function offsetMs(instantMs: number, timeZone: string): number {
  const wholeSecondMs = Math.floor(instantMs / 1000) * 1000;
  return wallClockMs(wholeSecondMs, timeZone) - wholeSecondMs;
}

/**
 * The local date of `instant` in `timeZone`.
 */
export function dateKeyInTimeZone(instant: Date, timeZone: string): RecurrenceDateKey {
  return formatDateKey(fromUtcMs(wallClockMs(instant.getTime(), timeZone)));
}

export function dueRuleToday(now: Date = new Date()): RecurrenceDateKey {
  return dateKeyInTimeZone(now, DUE_RULE_TIME_ZONE);
}

/**
 * The instant a session on `date` starts. It follows `java.time.ZonedDateTime.of`, which the backend uses:
 * a start time that daylight saving skips moves later by the length of the gap, and a start time that
 * occurs twice takes the earlier instant.
 */
export function sessionStartInstant(date: RecurrenceDateKey, startTime: string, timeZone: string): Date {
  const { hour, minute, second } = parseStartTime(startTime);
  const localMs = toUtcMs(parseDateKey(date)) + ((hour * 60 + minute) * 60 + second) * 1000;
  const offsetBefore = offsetMs(localMs - DAY_MS, timeZone);
  const offsetAfter = offsetMs(localMs + DAY_MS, timeZone);
  const instantBefore = localMs - offsetBefore;
  if (offsetBefore === offsetAfter || offsetMs(instantBefore, timeZone) === offsetBefore) {
    return new Date(instantBefore);
  }
  const instantAfter = localMs - offsetAfter;
  if (offsetMs(instantAfter, timeZone) === offsetAfter) {
    return new Date(instantAfter);
  }
  return new Date(instantBefore);
}
