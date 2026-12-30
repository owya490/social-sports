import { EventId } from "@/interfaces/EventTypes";
import { Frequency, RecurrenceDate, RecurrenceDateStatus } from "@/interfaces/RecurringEventTypes";
import {
  addDays,
  addMonthsClamped,
  addSeriesDate,
  isCustomSeries,
  newSeriesDates,
  removeSeriesDate,
  countScheduledDates,
  createDate,
  createsSessionImmediately,
  dateKeyInTimeZone,
  dayOfWeek,
  dueRuleToday,
  generatePatternDates,
  MAX_PATTERN_DATES,
  MAX_SCHEDULED_DATES,
  replaceScheduledDatesFromPattern,
  sessionStartInstant,
} from "../src/recurringEvents/recurrenceDates";

const scheduled: RecurrenceDate = { status: RecurrenceDateStatus.SCHEDULED, eventId: null };
const created = (eventId: string): RecurrenceDate => ({
  status: RecurrenceDateStatus.CREATED,
  eventId: eventId as EventId,
});
const cancelled: RecurrenceDate = { status: RecurrenceDateStatus.CANCELLED, eventId: null };

function localTime(instant: Date, timeZone: string): string {
  return new Intl.DateTimeFormat("en-AU", { timeZone, hourCycle: "h23", hour: "2-digit", minute: "2-digit" }).format(
    instant
  );
}

describe("recurrence date keys", () => {
  it.each(["2027-02-22", "2028-02-29", "2000-02-29"])("accepts %s", (key) => {
    expect(addDays(key, 0)).toBe(key);
  });

  it.each(["2027-02-29", "1900-02-29", "2027-13-01", "2027-04-31", "2027-2-22", "2027-02-22T00:00", ""])(
    "rejects %s",
    (key) => {
      expect(() => addDays(key, 0)).toThrow("Invalid date key");
    }
  );

  it("adds days across month, year and leap day boundaries", () => {
    expect(addDays("2027-01-31", 1)).toBe("2027-02-01");
    expect(addDays("2027-12-31", 1)).toBe("2028-01-01");
    expect(addDays("2028-02-28", 1)).toBe("2028-02-29");
    expect(addDays("2027-02-28", 1)).toBe("2027-03-01");
    expect(addDays("2027-03-01", -1)).toBe("2027-02-28");
  });

  it("rejects a date outside the years 0001 to 9999", () => {
    expect(() => addDays("0000-01-01", 0)).toThrow("Invalid date key");
    expect(() => addDays("9999-12-31", 1)).toThrow(RangeError);
    expect(() => addDays("0001-01-01", -1)).toThrow(RangeError);
    expect(() => addMonthsClamped("9999-12-31", 1)).toThrow(RangeError);
  });

  it("rejects a part of a day or month", () => {
    expect(() => addDays("2027-03-01", 0.5)).toThrow("whole number");
    expect(() => addMonthsClamped("2027-03-01", 0.5)).toThrow("whole number");
  });

  it("reads the weekday of a date", () => {
    expect(dayOfWeek("2027-02-22")).toBe(1);
    expect(dayOfWeek("2028-02-29")).toBe(2);
  });
});

describe("addMonthsClamped", () => {
  it.each([
    ["2027-01-31", 1, "2027-02-28"],
    ["2028-01-31", 1, "2028-02-29"],
    ["2027-01-31", 2, "2027-03-31"],
    ["2027-01-31", 3, "2027-04-30"],
    ["2027-03-31", -1, "2027-02-28"],
    ["2027-12-15", 1, "2028-01-15"],
    ["2027-01-15", -1, "2026-12-15"],
    ["2028-02-29", 12, "2029-02-28"],
  ])("moves %s by %i months to %s", (key, months, expected) => {
    expect(addMonthsClamped(key, months)).toBe(expected);
  });
});

describe("generatePatternDates", () => {
  it("fills weekly dates on the same weekday and includes the end date", () => {
    const dates = generatePatternDates({
      frequency: Frequency.WEEKLY,
      startDate: "2027-03-22",
      endDate: "2027-04-19",
    });

    expect(dates).toEqual(["2027-03-22", "2027-03-29", "2027-04-05", "2027-04-12", "2027-04-19"]);
    expect(dates.every((date) => dayOfWeek(date) === 1)).toBe(true);
  });

  it("fills fortnightly dates and stops before a date past the end", () => {
    expect(
      generatePatternDates({ frequency: Frequency.FORTNIGHTLY, startDate: "2028-02-15", endDate: "2028-03-27" })
    ).toEqual(["2028-02-15", "2028-02-29", "2028-03-14"]);
  });

  it("keeps the day of the month and clamps a monthly date to the last day of a shorter month", () => {
    expect(
      generatePatternDates({ frequency: Frequency.MONTHLY, startDate: "2027-01-31", endDate: "2027-07-31" })
    ).toEqual(["2027-01-31", "2027-02-28", "2027-03-31", "2027-04-30", "2027-05-31", "2027-06-30", "2027-07-31"]);
    expect(
      generatePatternDates({ frequency: Frequency.MONTHLY, startDate: "2028-01-30", endDate: "2028-03-30" })
    ).toEqual(["2028-01-30", "2028-02-29", "2028-03-30"]);
  });

  it("starts from a later date and keeps the pattern weekday", () => {
    expect(
      generatePatternDates(
        { frequency: Frequency.FORTNIGHTLY, startDate: "2027-03-01", endDate: "2027-04-30" },
        { fromDate: "2027-03-20" }
      )
    ).toEqual(["2027-03-29", "2027-04-12", "2027-04-26"]);
  });

  it("returns to the 31st when it starts after a short month", () => {
    expect(
      generatePatternDates(
        { frequency: Frequency.MONTHLY, startDate: "2027-01-31", endDate: "2027-05-31" },
        { fromDate: "2027-03-01" }
      )
    ).toEqual(["2027-03-31", "2027-04-30", "2027-05-31"]);
  });

  it("rejects a pattern with one date over the limit", () => {
    const startDate = "2027-01-04";
    const endDate = addDays(startDate, 7 * MAX_PATTERN_DATES);

    expect(() => generatePatternDates({ frequency: Frequency.WEEKLY, startDate, endDate })).toThrow(RangeError);
  });

  it("returns exactly the pattern date limit after skipping earlier dates", () => {
    const startDate = "2027-01-04";
    const fromDate = addDays(startDate, 7);
    const endDate = addDays(startDate, 7 * MAX_PATTERN_DATES);
    const dates = generatePatternDates({ frequency: Frequency.WEEKLY, startDate, endDate }, { fromDate });

    expect(dates).toHaveLength(MAX_PATTERN_DATES);
    expect(dates[0]).toBe(fromDate);
    expect(dates[MAX_PATTERN_DATES - 1]).toBe(endDate);
  });

  it("stops at the last valid year", () => {
    expect(
      generatePatternDates({ frequency: Frequency.WEEKLY, startDate: "9999-12-20", endDate: "9999-12-31" })
    ).toEqual(["9999-12-20", "9999-12-27"]);
  });

  it("rejects an unknown frequency", () => {
    expect(() =>
      generatePatternDates({ frequency: "DAILY" as Frequency, startDate: "2027-03-22", endDate: "2027-03-29" })
    ).toThrow("Unknown frequency");
  });

  it("returns no dates when the end is before the start", () => {
    expect(
      generatePatternDates({ frequency: Frequency.WEEKLY, startDate: "2027-03-22", endDate: "2027-03-21" })
    ).toEqual([]);
  });

  it("rejects an invalid end date", () => {
    expect(() =>
      generatePatternDates({ frequency: Frequency.WEEKLY, startDate: "2027-03-22", endDate: "2027-02-30" })
    ).toThrow("Invalid date key");
  });
});

describe("dates of a new series", () => {
  const pattern = { frequency: Frequency.WEEKLY, startDate: "2027-03-01", endDate: "2027-03-15" };

  it("gives the pattern dates when nothing changed", () => {
    expect(newSeriesDates(pattern)).toEqual(generatePatternDates(pattern));
  });

  it("removes and adds dates in date order, and undoes each change", () => {
    const removed = removeSeriesDate(undefined, "2027-03-08");
    expect(isCustomSeries(removed)).toBe(false);
    const changes = addSeriesDate(removed, "2027-03-03");
    expect(isCustomSeries(changes)).toBe(true);
    expect(newSeriesDates(pattern, changes)).toEqual(["2027-03-01", "2027-03-03", "2027-03-15"]);
    expect(removeSeriesDate(addSeriesDate(changes, "2027-03-08"), "2027-03-03")).toBeUndefined();
  });
});

describe("replaceScheduledDatesFromPattern", () => {
  it("replaces scheduled dates from the given date and keeps created, cancelled and earlier dates", () => {
    const dates = {
      "2027-03-01": scheduled,
      "2027-03-08": created("event-8"),
      "2027-03-15": scheduled,
      "2027-03-22": cancelled,
      "2027-03-29": scheduled,
      "2027-04-05": created("event-5"),
    };
    const fortnightly = generatePatternDates({
      frequency: Frequency.FORTNIGHTLY,
      startDate: "2027-03-08",
      endDate: "2027-04-19",
    });

    const result = replaceScheduledDatesFromPattern(dates, fortnightly, "2027-03-10");

    expect(result).toEqual({
      "2027-03-01": scheduled,
      "2027-03-08": created("event-8"),
      "2027-03-22": cancelled,
      "2027-04-05": created("event-5"),
      "2027-04-19": scheduled,
    });
    expect(countScheduledDates(result)).toBe(2);
  });

  it("keeps every pattern date when cancelled dates take some of them", () => {
    const pattern = { frequency: Frequency.WEEKLY, startDate: "2027-01-04", endDate: addDays("2027-01-04", 7 * 100) };
    const patternDates = generatePatternDates(pattern);
    const cancelledWithSession: RecurrenceDate = {
      status: RecurrenceDateStatus.CANCELLED,
      eventId: "event-2" as EventId,
    };

    const result = replaceScheduledDatesFromPattern(
      { [patternDates[1]]: cancelledWithSession, [patternDates[2]]: cancelled },
      patternDates,
      "2027-01-01"
    );

    expect(patternDates).toHaveLength(MAX_SCHEDULED_DATES + 2);
    expect(countScheduledDates(result)).toBe(MAX_SCHEDULED_DATES);
    expect(result[patternDates[1]]).toBe(cancelledWithSession);
    expect(result[patternDates[100]]).toEqual(scheduled);
  });

  it("keeps created and cancelled dates with their event IDs when the pattern excludes them", () => {
    const dates = {
      "2027-03-15": created("event-15"),
      "2027-03-22": { status: RecurrenceDateStatus.CANCELLED, eventId: "event-22" as EventId },
    };

    expect(replaceScheduledDatesFromPattern(dates, ["2027-03-29"], "2027-03-10")).toEqual({
      "2027-03-15": { status: RecurrenceDateStatus.CREATED, eventId: "event-15" },
      "2027-03-22": { status: RecurrenceDateStatus.CANCELLED, eventId: "event-22" },
      "2027-03-29": scheduled,
    });
  });

  it("removes an excluded scheduled date on fromDate and keeps the day before", () => {
    const dates = { "2027-03-14": scheduled, "2027-03-15": scheduled };

    expect(replaceScheduledDatesFromPattern(dates, ["2027-03-22"], "2027-03-15")).toEqual({
      "2027-03-14": scheduled,
      "2027-03-22": scheduled,
    });
  });

  it("adds no pattern date before the given date", () => {
    const weekly = generatePatternDates({
      frequency: Frequency.WEEKLY,
      startDate: "2027-03-01",
      endDate: "2027-03-22",
    });

    expect(Object.keys(replaceScheduledDatesFromPattern({}, weekly, "2027-03-15"))).toEqual([
      "2027-03-15",
      "2027-03-22",
    ]);
  });
});

describe("create date and immediate session creation", () => {
  it("counts the create date back across a month end", () => {
    expect(createDate("2027-03-02", 6)).toBe("2027-02-24");
    expect(createDate("2028-03-02", 6)).toBe("2028-02-25");
  });

  it.each([-1, 1.5])("rejects %p days before", (daysBefore) => {
    expect(() => createDate("2027-03-02", daysBefore)).toThrow("createDaysBefore");
  });

  // 2027-03-02T10:00Z is 21:00 on 2 March in Sydney.
  const now = new Date("2027-03-02T10:00:00Z");
  const creates = (
    date: string,
    createDaysBefore: number,
    overrides: { recurrenceEnabled?: boolean; end?: string } = {}
  ) =>
    createsSessionImmediately({
      date,
      createDaysBefore,
      recurrenceEnabled: overrides.recurrenceEnabled ?? true,
      sessionEnd: new Date(overrides.end ?? `${date}T08:00:00Z`),
      now,
    });

  it.each([
    ["2027-03-08", 6, true],
    ["2027-03-03", 6, true],
    ["2027-03-09", 6, false],
    ["2027-03-03", 0, false],
  ])("date %s with create %i days before creates a session immediately: %s", (date, createDaysBefore, expected) => {
    expect(creates(date, createDaysBefore)).toBe(expected);
  });

  it("requires the session end to be after now", () => {
    expect(creates("2027-03-02", 0, { end: "2027-03-02T08:00:00Z" })).toBe(false);
    expect(creates("2027-03-02", 0, { end: now.toISOString() })).toBe(false);
    expect(creates("2027-03-02", 0, { end: "2027-03-02T11:00:00Z" })).toBe(true);
  });

  it("does not create a session while generation is disabled", () => {
    expect(creates("2027-03-08", 6, { recurrenceEnabled: false })).toBe(false);
  });

  it("uses the Sydney date for a Perth series, as the cron does", () => {
    // 01:30 on 3 March in Sydney, 22:30 on 2 March in Perth.
    const lateEvening = new Date("2027-03-02T14:30:00Z");

    expect(dateKeyInTimeZone(lateEvening, "Australia/Perth")).toBe("2027-03-02");
    expect(
      createsSessionImmediately({
        date: "2027-03-04",
        createDaysBefore: 1,
        recurrenceEnabled: true,
        sessionEnd: new Date("2027-03-04T11:00:00Z"),
        now: lateEvening,
      })
    ).toBe(true);
  });

  it("takes today from the Sydney date that the cron uses", () => {
    expect(dueRuleToday(new Date("2027-03-01T12:59:00Z"))).toBe("2027-03-01");
    expect(dueRuleToday(new Date("2027-03-01T13:00:00Z"))).toBe("2027-03-02");
    expect(dueRuleToday(new Date("2027-07-01T13:59:00Z"))).toBe("2027-07-01");
    expect(dueRuleToday(new Date("2027-07-01T14:00:00Z"))).toBe("2027-07-02");
    expect(dueRuleToday(new Date("2027-10-02T13:59:00Z"))).toBe("2027-10-02");
    expect(dueRuleToday(new Date("2027-10-02T14:00:00Z"))).toBe("2027-10-03");
  });

  it("reads the local date of an instant in each series time zone", () => {
    const instant = new Date("2027-03-01T15:30:00Z");

    expect(dateKeyInTimeZone(instant, "Australia/Sydney")).toBe("2027-03-02");
    expect(dateKeyInTimeZone(instant, "Australia/Brisbane")).toBe("2027-03-02");
    expect(dateKeyInTimeZone(instant, "Australia/Perth")).toBe("2027-03-01");
  });
});

describe("sessionStartInstant", () => {
  it.each(["19:00", "00:00", "23:59"])("accepts start time %s", (startTime) => {
    expect(sessionStartInstant("2027-02-22", startTime, "UTC").toISOString()).toBe(`2027-02-22T${startTime}:00.000Z`);
  });

  it.each([
    ["Australia/Sydney", "2027-02-22", "2027-02-22T08:00:00.000Z"],
    ["Australia/Sydney", "2027-07-05", "2027-07-05T09:00:00.000Z"],
    ["Australia/Brisbane", "2027-02-22", "2027-02-22T09:00:00.000Z"],
    ["Australia/Brisbane", "2027-07-05", "2027-07-05T09:00:00.000Z"],
    ["Australia/Perth", "2027-02-22", "2027-02-22T11:00:00.000Z"],
    ["Australia/Perth", "2027-07-05", "2027-07-05T11:00:00.000Z"],
  ])("starts a 19:00 session in %s on %s at %s", (timeZone, date, expected) => {
    expect(sessionStartInstant(date, "19:00", timeZone).toISOString()).toBe(expected);
  });

  it.each(["Australia/Sydney", "Australia/Brisbane", "Australia/Perth"])(
    "keeps a weekly %s session at 19:00 local time across both daylight saving changes",
    (timeZone) => {
      const dates = [
        ...generatePatternDates({ frequency: Frequency.WEEKLY, startDate: "2027-03-22", endDate: "2027-04-19" }),
        ...generatePatternDates({ frequency: Frequency.WEEKLY, startDate: "2027-09-20", endDate: "2027-10-18" }),
      ];

      for (const date of dates) {
        const instant = sessionStartInstant(date, "19:00", timeZone);
        expect(dateKeyInTimeZone(instant, timeZone)).toBe(date);
        expect(localTime(instant, timeZone)).toBe("19:00");
      }
    }
  );

  it("moves a start time that Sydney skips later by the length of the gap", () => {
    const instant = sessionStartInstant("2027-10-03", "02:30", "Australia/Sydney");

    expect(instant.toISOString()).toBe("2027-10-02T16:30:00.000Z");
    expect(localTime(instant, "Australia/Sydney")).toBe("03:30");
  });

  it.each([
    ["2027-10-03", "02:00", "2027-10-02T16:00:00.000Z"],
    ["2027-10-03", "03:00", "2027-10-02T16:00:00.000Z"],
    ["2027-04-04", "02:00", "2027-04-03T15:00:00.000Z"],
    ["2027-04-04", "02:30", "2027-04-03T15:30:00.000Z"],
    ["2027-04-04", "03:00", "2027-04-03T17:00:00.000Z"],
  ])("on a Sydney change day starts %s %s at %s", (date, startTime, expected) => {
    expect(sessionStartInstant(date, startTime, "Australia/Sydney").toISOString()).toBe(expected);
  });

  it("handles the 30-minute daylight saving change of Lord Howe Island", () => {
    expect(sessionStartInstant("2027-10-03", "02:15", "Australia/Lord_Howe").toISOString()).toBe(
      "2027-10-02T15:45:00.000Z"
    );
    expect(sessionStartInstant("2027-04-04", "01:45", "Australia/Lord_Howe").toISOString()).toBe(
      "2027-04-03T14:45:00.000Z"
    );
  });

  it("starts a midnight session on its own date", () => {
    const instant = sessionStartInstant("2027-10-03", "00:00", "Australia/Sydney");

    expect(instant.toISOString()).toBe("2027-10-02T14:00:00.000Z");
    expect(dateKeyInTimeZone(instant, "Australia/Sydney")).toBe("2027-10-03");
  });

  it("preserves seconds in an existing series start time", () => {
    expect(sessionStartInstant("2027-02-22", "19:00:30", "Australia/Sydney").toISOString()).toBe(
      "2027-02-22T08:00:30.000Z"
    );
  });

  it.each(["7:00", "24:00", "19:60", "19:00:60", ""])("rejects start time %p", (startTime) => {
    expect(() => sessionStartInstant("2027-02-22", startTime, "Australia/Sydney")).toThrow("Invalid start time");
  });

  it.each(["Australia/Atlantis", "", undefined])("rejects time zone %p", (timeZone) => {
    expect(() => sessionStartInstant("2027-02-22", "19:00", timeZone as string)).toThrow(RangeError);
    expect(() => dateKeyInTimeZone(new Date("2027-02-22T00:00:00Z"), timeZone as string)).toThrow(RangeError);
  });
});
