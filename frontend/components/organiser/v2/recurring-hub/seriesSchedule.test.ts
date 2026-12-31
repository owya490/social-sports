import { EventId } from "@/interfaces/EventTypes";
import { Frequency, RecurrenceDate, RecurrenceDateStatus, RecurrenceSchedule } from "@/interfaces/RecurringEventTypes";
import {
  buildSeriesDateEntries,
  savedPatternDates,
  diffSeriesSchedule,
  formatSeriesDate,
  isSameSchedule,
  scheduledDateNote,
  monthGridDates,
  SeriesScheduleDiffInput,
} from "./seriesSchedule";

const scheduled: RecurrenceDate = { status: RecurrenceDateStatus.SCHEDULED, eventId: null };
const cancelled: RecurrenceDate = { status: RecurrenceDateStatus.CANCELLED, eventId: null };
const created = (eventId: string): RecurrenceDate => ({
  status: RecurrenceDateStatus.CREATED,
  eventId: eventId as EventId,
});

function schedule(
  dates: Record<string, RecurrenceDate>,
  overrides: Partial<RecurrenceSchedule> = {}
): RecurrenceSchedule {
  return {
    dates,
    startTime: "19:00",
    timeZone: "Australia/Sydney",
    createDaysBefore: 6,
    reservedSlots: [],
    version: 3,
    lastPattern: null,
    ...overrides,
  };
}

// 10:00 on Wednesday 3 March 2027 in Sydney.
const now = new Date("2027-03-02T23:00:00Z");
const oneHourMs = 60 * 60 * 1000;

describe("buildSeriesDateEntries", () => {
  it("sorts dates and tells scheduled, past, created, cancelled and deleted dates apart", () => {
    const entries = buildSeriesDateEntries(
      schedule({
        "2027-03-15": cancelled,
        "2027-03-01": created("event-1"),
        "2027-03-02": scheduled,
        "2027-03-03": scheduled,
        "2027-03-08": { status: RecurrenceDateStatus.CANCELLED, eventId: "event-8" as EventId },
        "2027-02-22": cancelled,
      }),
      [],
      oneHourMs,
      now
    );

    expect(entries.map(({ date, kind }) => [date, kind])).toEqual([
      ["2027-02-22", "cancelled"],
      ["2027-03-01", "created"],
      ["2027-03-02", "notCreated"],
      ["2027-03-03", "scheduled"],
      ["2027-03-08", "deleted"],
      ["2027-03-15", "cancelled"],
    ]);
    expect(entries.filter((entry) => entry.canUndoCancel).map((entry) => entry.date)).toEqual(["2027-03-15"]);
  });

  it.each([
    ["2027-03-03T01:00:00Z", "notCreated"],
    ["2027-03-03T00:30:00Z", "notCreated"],
    ["2027-03-03T00:29:00Z", "scheduled"],
  ])("marks a date %s as %s for a 11:30 Sydney end time", (instant, kind) => {
    const entries = buildSeriesDateEntries(
      schedule({ "2027-03-03": scheduled }, { startTime: "10:30" }),
      [],
      oneHourMs,
      new Date(instant)
    );

    expect(entries[0].kind).toBe(kind);
  });

  it("uses the series time zone for end times and moved sessions", () => {
    const sessions = [
      { eventId: "event-1" as EventId, name: "Badminton", start: new Date("2027-03-01T11:00:00Z") },
      { eventId: "event-2" as EventId, name: "Badminton", start: new Date("2027-03-09T11:00:00Z") },
    ];

    const entries = buildSeriesDateEntries(
      schedule(
        { "2027-03-01": created("event-1"), "2027-03-08": created("event-2"), "2027-03-02": scheduled },
        {
          timeZone: "Australia/Perth",
        }
      ),
      sessions,
      oneHourMs,
      now
    );

    expect(entries.find((entry) => entry.date === "2027-03-01")).toMatchObject({
      session: sessions[0],
      sessionDate: null,
    });
    expect(entries.find((entry) => entry.date === "2027-03-08")).toMatchObject({
      session: sessions[1],
      sessionDate: "2027-03-09",
    });
    // 07:00 on 3 March in Perth, so 2 March has passed.
    expect(entries.find((entry) => entry.date === "2027-03-02")?.kind).toBe("notCreated");
  });
});

describe("month grid", () => {
  it.each([
    ["2027-02", 28, "2027-02-01", "2027-02-28"],
    ["2027-03", 35, "2027-03-01", "2027-04-04"],
    ["2027-08", 42, "2027-07-26", "2027-09-05"],
    ["2028-02", 35, "2028-01-31", "2028-03-05"],
  ])("covers %s with whole weeks from Monday", (month, length, first, last) => {
    const dates = monthGridDates(month);

    expect(dates).toHaveLength(length);
    expect(dates[0]).toBe(first);
    expect(dates[dates.length - 1]).toBe(last);
  });

  it("formats a date key without the browser time zone", () => {
    expect(formatSeriesDate("2027-02-22", "short")).toBe("Mon 22 Feb");
    expect(formatSeriesDate("2027-02-22", "long")).toBe("Monday 22 February 2027");
  });
});

describe("diffSeriesSchedule", () => {
  const before = schedule({
    "2027-03-01": created("event-1"),
    "2027-03-08": scheduled,
    "2027-03-15": scheduled,
    "2027-03-22": cancelled,
  });
  const input = (overrides: Partial<SeriesScheduleDiffInput>): SeriesScheduleDiffInput => ({
    before,
    after: before,
    recurrenceEnabled: true,
    seriesActive: true,
    sessionDurationMs: oneHourMs,
    now,
    ...overrides,
  });

  it("reports no changes for the same schedule when no dates are due", () => {
    expect(diffSeriesSchedule(input({ now: new Date("2027-03-01T00:00:00Z") }))).toMatchObject({
      added: [],
      removed: [],
      hasChanges: false,
    });
  });

  it("lists added, restored, removed and cancelled dates and the sessions created immediately", () => {
    const diff = diffSeriesSchedule(
      input({
        after: schedule({
          "2027-03-01": created("event-1"),
          "2027-03-08": cancelled,
          "2027-03-09": scheduled,
          "2027-03-22": scheduled,
          "2027-04-05": scheduled,
        }),
      })
    );

    expect(diff.added).toEqual(["2027-03-09", "2027-03-22", "2027-04-05"]);
    expect(diff.removed).toEqual(["2027-03-08", "2027-03-15"]);
    expect([...diff.createdImmediately]).toEqual(["2027-03-09"]);
    expect(diff.hasChanges).toBe(true);
  });

  it("shows no immediate creation while the series does not create sessions", () => {
    const diff = diffSeriesSchedule(input({ after: schedule({ "2027-03-04": scheduled }), recurrenceEnabled: false }));

    expect(diff.added).toEqual(["2027-03-04"]);
    expect(diff.createdImmediately.size).toBe(0);
  });

  it("includes an ongoing session after a lead-time increase and skips ended dates", () => {
    const after = schedule(
      { "2027-03-02": scheduled, "2027-03-03": scheduled, "2027-03-08": scheduled, "2027-03-15": scheduled },
      {
        createDaysBefore: 12,
        startTime: "09:30",
      }
    );

    const diff = diffSeriesSchedule(input({ before: { ...after, createDaysBefore: 6, startTime: "19:00" }, after }));

    expect([...diff.createdImmediately]).toEqual(["2027-03-03", "2027-03-08", "2027-03-15"]);
    expect(diff.startTimeChanged).toBe(true);
    expect(diff.hasChanges).toBe(true);
  });

  it("includes due dates when an inactive series gains a scheduled date", () => {
    const after = schedule({ "2027-03-08": scheduled, "2027-03-22": scheduled });
    const diff = diffSeriesSchedule(input({ after, seriesActive: false }));

    expect(diff.added).toEqual(["2027-03-22"]);
    expect([...diff.createdImmediately]).toEqual(["2027-03-08"]);
  });

  it("lists created dates outside the new pattern from its start date or today", () => {
    const unchanged = schedule({
      "2027-02-22": created("event-0"),
      "2027-03-04": created("event-4"),
      "2027-03-05": created("event-5"),
    });
    const patternChange = input({ before: unchanged, after: unchanged, patternDates: ["2027-03-03", "2027-03-10"] });

    expect(diffSeriesSchedule(patternChange).createdOutsidePattern).toEqual([
      { date: "2027-03-04", eventId: "event-4", sessionDate: "2027-03-04" },
      { date: "2027-03-05", eventId: "event-5", sessionDate: "2027-03-05" },
    ]);
    expect(diffSeriesSchedule({ ...patternChange, patternFromDate: "2027-03-05" }).createdOutsidePattern).toEqual([
      { date: "2027-03-05", eventId: "event-5", sessionDate: "2027-03-05" },
    ]);
  });

  it("matches moved sessions to the new pattern by their actual dates", () => {
    const movedOut = "moved-out" as EventId;
    const movedIn = "moved-in" as EventId;
    const unchanged = schedule({ "2027-03-04": created(movedOut), "2027-03-05": created(movedIn) });
    const sessionStarts = new Map([
      [movedOut, new Date("2027-03-06T08:00:00Z")],
      [movedIn, new Date("2027-03-04T08:00:00Z")],
    ]);
    const diff = diffSeriesSchedule(input({
      before: unchanged, after: unchanged, patternDates: ["2027-03-04"], sessionStarts,
    }));

    expect(diff.createdOutsidePattern).toEqual([
      { date: "2027-03-04", eventId: movedOut, sessionDate: "2027-03-06" },
    ]);
  });

  it.each<[number, number, boolean]>([
    [99, 99, false],
    [99, 100, true],
    [100, 101, true],
    [101, 100, false],
  ])("checks the limit when the scheduled count goes from %i to %i", (beforeCount, afterCount, tooManyDates) => {
    const dates = Array.from({ length: 101 }, (_, day) => [
      new Date(Date.UTC(2027, 3, 1 + day)).toISOString().slice(0, 10),
      scheduled,
    ]);

    const diff = diffSeriesSchedule(
      input({
        before: schedule(Object.fromEntries(dates.slice(0, beforeCount))),
        after: schedule(Object.fromEntries(dates.slice(0, afterCount))),
      })
    );

    expect(diff).toMatchObject({ scheduledCount: afterCount, tooManyDates });
  });
});

describe("isSameSchedule", () => {
  const slot = { email: "a@example.com", name: "A", slots: 1 };
  const pattern = { frequency: Frequency.WEEKLY, startDate: "2027-03-04", endDate: "2027-03-11" };
  const saved = schedule(
    { "2027-03-04": scheduled, "2027-03-11": created("event-1") },
    { startTime: "19:00:00", reservedSlots: [slot], lastPattern: pattern }
  );

  it("ignores how equal values are written", () => {
    expect(isSameSchedule(saved, {
      ...saved,
      dates: { "2027-03-11": saved.dates["2027-03-11"], "2027-03-04": { status: RecurrenceDateStatus.SCHEDULED } },
      startTime: "19:00",
      reservedSlots: [{ ...slot }],
      lastPattern: { ...pattern },
    })).toBe(true);
  });

  it.each<[string, Partial<RecurrenceSchedule>]>([
    ["a date is added", { dates: { ...saved.dates, "2027-03-18": scheduled } }],
    ["a date is removed", { dates: { "2027-03-04": scheduled } }],
    ["a date is cancelled", { dates: { ...saved.dates, "2027-03-04": cancelled } }],
    ["a session changes", { dates: { ...saved.dates, "2027-03-11": created("event-2") } }],
    ["the start time changes", { startTime: "19:30" }],
    ["the create days change", { createDaysBefore: 2 }],
    ["the create days are empty", { createDaysBefore: Number.NaN }],
    ["a reserved email changes", { reservedSlots: [{ ...slot, email: "b@example.com" }] }],
    ["a reserved name changes", { reservedSlots: [{ ...slot, name: "B" }] }],
    ["a reserved count changes", { reservedSlots: [{ ...slot, slots: 2 }] }],
    ["a reservation is removed", { reservedSlots: [] }],
    ["the frequency changes", { lastPattern: { ...pattern, frequency: Frequency.MONTHLY } }],
    ["the first date changes", { lastPattern: { ...pattern, startDate: "2027-03-05" } }],
    ["the end date changes", { lastPattern: { ...pattern, endDate: "2027-03-18" } }],
  ])("sees an edit when %s", (_case, edit) => {
    expect(isSameSchedule(saved, { ...saved, ...edit })).toBe(false);
  });
});

describe("scheduledDateNote", () => {
  // 10:00 on 3 March 2027 in Sydney.
  const note = (overrides: Partial<Parameters<typeof scheduledDateNote>[0]> = {}) => scheduledDateNote({
    date: "2027-03-20",
    schedule: schedule({}, { createDaysBefore: 14 }),
    willOpen: true,
    unsaved: false,
    now,
    deadlineBeforeStartMs: 0,
    paused: false,
    acceptsBookings: true,
    soldOut: false,
    ...overrides,
  });

  it.each([
    ["people can book", {}, "Bookings open Sat 6 Mar"],
    ["bookings are paused", { paused: true }, "Session will be created Sat 6 Mar, with bookings paused"],
    ["payments are off", { acceptsBookings: false }, "Session will be created Sat 6 Mar. Bookings are off for this series"],
    ["the session can be full", { soldOut: true }, "Session will be created Sat 6 Mar"],
    ["registration closes first", { deadlineBeforeStartMs: 30 * 24 * oneHourMs }, "Session will be created Sat 6 Mar, after registration closes"],
    ["sessions do not open", { willOpen: false }, "Will not open automatically"],
    ["a due date is not created", { date: "2027-03-04" }, "Not created yet"],
    ["sessions are not created and bookings are paused", { willOpen: false, paused: true }, "Will not be created automatically"],
    ["the typed number of days is too large", { schedule: schedule({}, { createDaysBefore: 1e12 }) }, ""],
    ["the series is in Brisbane in summer", {
      date: "2027-01-20",
      now: new Date("2026-12-30T00:00:00Z"),
      schedule: schedule({}, { createDaysBefore: 14, timeZone: "Australia/Brisbane" }),
    }, "Bookings open Tue 5 Jan"],
    ["a save opens a due date", { date: "2027-03-04", unsaved: true }, "Bookings open when you save"],
  ])("says when %s", (_case, overrides, expected) => {
    expect(note(overrides)).toBe(expected);
  });
});

describe("savedPatternDates", () => {
  const monthly = (startDate: string) => ({ frequency: Frequency.MONTHLY, startDate, endDate: "2027-05-28" });

  // A converted series can have other days than these dates near a month end.
  it.each(["2027-01-01", "2027-01-28", "2027-01-31"])("is unknown for a monthly pattern from %s", (startDate) => {
    expect(savedPatternDates(monthly(startDate), "2027-01-01")).toBeUndefined();
  });

  it("lists the dates of other patterns", () => {
    expect(savedPatternDates(monthly("2027-01-27"), "2027-04-01")).toEqual(["2027-04-27", "2027-05-27"]);
    expect(savedPatternDates(null, "2027-01-01")).toBeUndefined();
  });
});
