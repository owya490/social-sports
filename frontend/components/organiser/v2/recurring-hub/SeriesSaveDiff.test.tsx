import { EventId } from "@/interfaces/EventTypes";
import {
  RecurrenceDate,
  RecurrenceDateKey,
  RecurrenceDateStatus,
  RecurrenceSchedule,
} from "@/interfaces/RecurringEventTypes";
import { replaceScheduledDatesFromPattern } from "@/services/src/recurringEvents/recurrenceDates";
import { renderToStaticMarkup } from "react-dom/server";
import { EventHubGhostButton, EventHubPrimaryButton } from "../event-hub/EventHubStage";
import { SeriesDateActionButton } from "./SeriesDateActionButton";
import { SeriesSaveDiff, SeriesSaveDiffProps } from "./SeriesSaveDiff";

jest.mock("../event-hub/EventHubStage", () => {
  const actual = jest.requireActual("../event-hub/EventHubStage");
  return {
    ...actual,
    EventHubGhostButton: jest.fn(actual.EventHubGhostButton),
    EventHubPrimaryButton: jest.fn(actual.EventHubPrimaryButton),
  };
});

jest.mock("./SeriesDateActionButton", () => {
  const actual = jest.requireActual("./SeriesDateActionButton");
  return { SeriesDateActionButton: jest.fn(actual.SeriesDateActionButton) };
});

const backButton = jest.mocked(EventHubGhostButton);
const saveButton = jest.mocked(EventHubPrimaryButton);
const actionButton = jest.mocked(SeriesDateActionButton);

const scheduled: RecurrenceDate = { status: RecurrenceDateStatus.SCHEDULED, eventId: null };
const opensImmediately = "Opens for booking immediately";
const schedule: RecurrenceSchedule = {
  dates: { "2027-03-15": scheduled },
  startTime: "19:00",
  timeZone: "Australia/Sydney",
  createDaysBefore: 6,
  reservedSlots: [],
  version: 4,
  lastPattern: null,
};

function dateRow(markup: string, date: RecurrenceDateKey) {
  return markup.match(new RegExp(`<li[^>]*data-date="${date}"[^>]*>.*?</li>`))?.[0];
}

describe("SeriesSaveDiff", () => {
  const scheduleWith100Dates = {
    ...schedule,
    dates: Object.fromEntries(
      Array.from({ length: 100 }, (_, day) => [
        new Date(Date.UTC(2027, 3, 1 + day)).toISOString().slice(0, 10),
        scheduled,
      ])
    ),
  };
  const props: SeriesSaveDiffProps = {
    before: schedule,
    after: schedule,
    recurrenceEnabled: true,
    seriesActive: true,
    paused: false,
    sessionDurationMs: 2 * 60 * 60 * 1000,
    registrationDeadlineBeforeStartMs: 60 * 60 * 1000,
    // Sydney has reached 3 March, so a 9 March date is due even though it is still 2 March in UTC.
    now: new Date("2027-03-02T23:00:00Z"),
    onConfirm: jest.fn(),
    onBack: jest.fn(),
    onCancelSession: jest.fn(),
  };

  beforeEach(() => {
    jest.clearAllMocks();
  });

  it("lists added and removed dates and labels only the due date as opening immediately", () => {
    const after = { ...schedule, dates: { "2027-03-09": scheduled, "2027-03-10": scheduled } };
    const markup = renderToStaticMarkup(<SeriesSaveDiff {...props} after={after} />);

    const added = markup.match(/<section aria-label="Dates added">.*?<\/section>/)?.[0] ?? "";
    const removed = markup.match(/<section aria-label="Dates removed">.*?<\/section>/)?.[0] ?? "";
    expect(dateRow(added, "2027-03-09")).toContain("Tuesday 9 March 2027");
    expect(dateRow(added, "2027-03-09")).toContain(opensImmediately);
    expect(dateRow(added, "2027-03-10")).toContain("Wednesday 10 March 2027");
    expect(dateRow(added, "2027-03-10")).not.toContain(opensImmediately);
    expect(dateRow(removed, "2027-03-15")).toContain("Monday 15 March 2027");
  });

  it("calls a date that the organiser cancelled Dates cancelled", () => {
    const after = { ...schedule, dates: { "2027-03-15": { status: RecurrenceDateStatus.CANCELLED, eventId: null } } };
    const markup = renderToStaticMarkup(<SeriesSaveDiff {...props} after={after} />);

    const cancelled = markup.match(/<section aria-label="Dates cancelled">.*?<\/section>/)?.[0] ?? "";
    expect(dateRow(cancelled, "2027-03-15")).toContain("Monday 15 March 2027");
    expect(markup).not.toContain('aria-label="Dates removed"');
  });

  it.each([
    { reason: "its registration deadline has passed", recurrenceEnabled: true, startTime: "10:30" },
    { reason: "generation is off", recurrenceEnabled: false, startTime: "19:00" },
  ])("does not show immediate booking when $reason", ({ recurrenceEnabled, startTime }) => {
    const after = { ...schedule, startTime, dates: { "2027-03-03": scheduled } };
    const markup = renderToStaticMarkup(
      <SeriesSaveDiff {...props} after={after} recurrenceEnabled={recurrenceEnabled} />
    );

    expect(dateRow(markup, "2027-03-03")).toContain("Wednesday 3 March 2027");
    expect(dateRow(markup, "2027-03-03")).not.toContain(opensImmediately);
    if (recurrenceEnabled) {
      expect(dateRow(markup, "2027-03-03")).toContain("Created immediately, registration closed");
      expect(markup).not.toContain("is off.");
    } else {
      expect(markup).toContain("is off. Scheduled dates do not become sessions automatically until you turn it on.");
    }
  });

  it.each([
    [true, "This save turns off"],
    [false, "This save turns on"],
  ])("says in words when the automatic setting changes from %s", (recurrenceWasEnabled, expected) => {
    const markup = renderToStaticMarkup(
      <SeriesSaveDiff {...props} recurrenceEnabled={!recurrenceWasEnabled} recurrenceWasEnabled={recurrenceWasEnabled} />
    );

    expect(markup).toContain(`${expected} &quot;Create new sessions automatically&quot;.`);
  });

  it("does not say that an ended series with no new date creates sessions", () => {
    const markup = renderToStaticMarkup(<SeriesSaveDiff {...props} seriesActive={false} recurrenceWasEnabled={false} />);

    expect(markup).toContain("This series is inactive.");
    expect(markup).not.toContain("become sessions automatically");
  });

  it("lists unchanged dates that open on save when the lead time grows", () => {
    const after = { ...schedule, createDaysBefore: 12 };
    const markup = renderToStaticMarkup(<SeriesSaveDiff {...props} after={after} />);

    const alsoCreated =
      markup.match(/<section aria-label="Also created when you save">.*?<\/section>/)?.[0] ?? "";
    expect(dateRow(alsoCreated, "2027-03-15")).toContain("Monday 15 March 2027");
    expect(dateRow(alsoCreated, "2027-03-15")).toContain(opensImmediately);
    expect(markup).not.toContain('aria-label="Dates added"');
    expect(markup).toContain("Sessions are created 12 days before instead of 6.");
  });

  it("shows immediate creation for added and unchanged dates when bookings are paused", () => {
    const after = { ...schedule, createDaysBefore: 12, dates: { ...schedule.dates, "2027-03-09": scheduled } };
    const markup = renderToStaticMarkup(<SeriesSaveDiff {...props} after={after} paused />);

    const alsoCreated = markup.match(/<section aria-label="Also created when you save">.*?<\/section>/)?.[0] ?? "";
    expect(dateRow(alsoCreated, "2027-03-15")).toContain("Created immediately, bookings paused");
    expect(dateRow(markup, "2027-03-09")).toContain("Created immediately, bookings paused");
    expect(markup).not.toContain(opensImmediately);
  });

  it("says when the reserved slots change", () => {
    const slot = { email: "player@example.com", name: "Player", slots: 2 };
    const before = { ...schedule, reservedSlots: [slot] };
    const message = "Reserved slots change for new sessions. Sessions that exist keep theirs.";

    const changed = { ...before, reservedSlots: [{ ...slot, slots: 5 }] };
    expect(renderToStaticMarkup(<SeriesSaveDiff {...props} before={before} after={changed} />)).toContain(message);
    const unchanged = { ...before, reservedSlots: [{ ...slot }] };
    expect(renderToStaticMarkup(<SeriesSaveDiff {...props} before={before} after={unchanged} />)).not.toContain(message);
  });

  it("does not promise open bookings when existing reservations could fill a due session", () => {
    const before = { ...schedule, reservedSlots: [{ email: "player@example.com", name: "Player", slots: 4 }] };
    const after = { ...before, createDaysBefore: 12 };
    const markup = renderToStaticMarkup(<SeriesSaveDiff {...props} before={before} after={after} />);

    expect(dateRow(markup, "2027-03-15")).toContain("Created immediately");
    expect(markup).not.toContain(opensImmediately);
  });

  it("uses singular day when the new lead time is one day", () => {
    const after = { ...schedule, createDaysBefore: 1 };
    const markup = renderToStaticMarkup(<SeriesSaveDiff {...props} after={after} />);

    expect(markup).toContain("Sessions are created 1 day before instead of 6.");
  });

  it("shows immediate creation without promising booking when payments are off", () => {
    const after = { ...schedule, dates: { "2027-03-09": scheduled } };
    const markup = renderToStaticMarkup(<SeriesSaveDiff {...props} after={after} acceptsBookings={false} />);

    expect(dateRow(markup, "2027-03-09")).toContain("Created immediately");
    expect(markup).not.toContain(opensImmediately);
  });

  it("allows a start-time change for a schedule that already has 100 dates", () => {
    const markup = renderToStaticMarkup(
      <SeriesSaveDiff
        {...props}
        before={scheduleWith100Dates}
        after={{ ...scheduleWith100Dates, startTime: "20:30" }}
      />
    );

    expect(markup).toContain(
      "Scheduled dates start at 8:30 pm instead of 7:00 pm. Sessions that exist keep their time."
    );
    expect(markup).not.toContain('role="alert"');
    expect(saveButton.mock.calls[0][0].disabled).toBe(false);
  });

  it("keeps a published session outside the new pattern and offers to cancel it", () => {
    const eventId = "event-8" as EventId;
    const dates = {
      ...schedule.dates,
      "2027-03-08": { status: RecurrenceDateStatus.CREATED, eventId },
      "2027-03-22": { status: RecurrenceDateStatus.CREATED, eventId: "event-22" as EventId },
    };
    const before = { ...schedule, dates };
    const markup = renderToStaticMarkup(
      <SeriesSaveDiff {...props} before={before} after={before} patternDates={["2027-03-15", "2027-03-22"]} />
    );

    expect(markup).toContain('aria-label="Sessions outside the new pattern"');
    expect(dateRow(markup, "2027-03-08")).toContain("Mon 8 Mar already has a session, which stays.");
    expect(dateRow(markup, "2027-03-08")).toContain(">Cancel session</button>");
    expect(markup).not.toContain('data-date="2027-03-22"');
    expect(actionButton).toHaveBeenCalledTimes(1);
    expect(actionButton.mock.calls[0][0].disabled).toBe(false);
    actionButton.mock.calls[0][0].onClick();
    expect(props.onCancelSession).toHaveBeenCalledWith("2027-03-08", eventId);
  });

  it("shows the actual day for a published session moved to today", () => {
    const eventId = "moved-event" as EventId;
    const before = {
      ...schedule,
      dates: { "2027-03-02": { status: RecurrenceDateStatus.CREATED, eventId } },
    };
    const sessionStarts = new Map([[eventId, new Date("2027-03-03T08:00:00Z")]]);
    const markup = renderToStaticMarkup(
      <SeriesSaveDiff {...props} before={before} after={before} patternDates={["2027-03-10"]} sessionStarts={sessionStarts} />
    );

    expect(dateRow(markup, "2027-03-03")).toContain("Wed 3 Mar already has a session, which stays.");
    actionButton.mock.calls[0][0].onClick();
    expect(props.onCancelSession).toHaveBeenCalledWith("2027-03-02", eventId);
  });

  it("warns when the pattern adds or keeps a date at the start of a moved session", () => {
    const eventId = "moved-event" as EventId;
    const patternDates = ["2026-12-23"];
    const sessionStarts = new Map([[eventId, new Date("2026-12-23T08:00:00Z")]]);
    const before = {
      ...schedule,
      dates: { "2026-12-22": { status: RecurrenceDateStatus.CREATED, eventId } },
    };
    const after = {
      ...before,
      dates: replaceScheduledDatesFromPattern(before.dates, patternDates, "2026-12-20"),
    };
    const preview = { ...props, before, after, sessionStarts, patternDates, now: new Date("2026-12-20T00:00:00Z") };

    for (const current of [before, after]) {
      const markup = renderToStaticMarkup(<SeriesSaveDiff {...preview} before={current} />);
      expect(markup).toMatch(/role="alert"[^>]*>A scheduled session starts at the same time\./);
      expect(markup).toContain("Wed 23 Dec already has a session, which stays.");
    }
    actionButton.mock.calls[0][0].onClick();
    expect(props.onCancelSession).toHaveBeenCalledWith("2026-12-22", eventId);

    const differentTime = renderToStaticMarkup(<SeriesSaveDiff {...preview} after={{ ...after, startTime: "20:00" }} />);
    expect(differentTime).not.toContain("A scheduled session starts at the same time.");
  });

  it("calls onConfirm and onBack from the enabled buttons", () => {
    const markup = renderToStaticMarkup(<SeriesSaveDiff {...props} />);

    expect(markup).toContain("Save schedule");
    expect(markup).toContain(">Back</button>");
    const [save] = saveButton.mock.calls[0];
    const [back] = backButton.mock.calls[0];
    expect(save.disabled).toBe(false);
    expect(back.disabled).toBe(false);
    save.onClick?.();
    back.onClick?.();
    expect(props.onConfirm).toHaveBeenCalledTimes(1);
    expect(props.onBack).toHaveBeenCalledTimes(1);
  });

  it("shows an alert and disables Save when the scheduled count increases above 99", () => {
    const markup = renderToStaticMarkup(<SeriesSaveDiff {...props} after={scheduleWith100Dates} />);

    expect(markup).toContain('role="alert"');
    expect(markup).toContain("This change would increase the number of scheduled dates to 100, above the limit of 99.");
    expect(saveButton.mock.calls[0][0].disabled).toBe(true);
    expect(backButton.mock.calls[0][0].disabled).toBe(false);
  });

  it("disables Save, Back and Cancel session while saving", () => {
    const before = {
      ...schedule,
      dates: { "2027-03-08": { status: RecurrenceDateStatus.CREATED, eventId: "event-8" as EventId } },
    };
    const markup = renderToStaticMarkup(
      <SeriesSaveDiff {...props} before={before} after={before} patternDates={["2027-03-15"]} saving />
    );

    expect(markup).toContain("Saving…");
    expect(saveButton.mock.calls[0][0].disabled).toBe(true);
    expect(backButton.mock.calls[0][0].disabled).toBe(true);
    expect(markup).toMatch(/<button[^>]*\bdisabled=""[^>]*>Cancel session<\/button>/);
  });

  it("says when the save does not change any dates", () => {
    const markup = renderToStaticMarkup(<SeriesSaveDiff {...props} />);

    expect(markup).toContain("This save does not change any dates.");
  });

  it("reports a change when the save opens an existing date for booking", () => {
    const dueSchedule = { ...schedule, dates: { "2027-03-09": scheduled } };
    const markup = renderToStaticMarkup(<SeriesSaveDiff {...props} before={dueSchedule} after={dueSchedule} />);

    expect(dateRow(markup, "2027-03-09")).toContain(opensImmediately);
    expect(markup).not.toContain("This save does not change any dates.");
  });

  it("does not promise immediate publication when enabling an inactive series without adding dates", () => {
    const before = { ...schedule, createDaysBefore: 0, dates: { "2027-03-09": scheduled } };
    const markup = renderToStaticMarkup(
      <SeriesSaveDiff {...props} before={before} after={{ ...before, createDaysBefore: 6 }} seriesActive={false} />
    );

    expect(markup).not.toContain(opensImmediately);
    expect(markup).toContain("Add or restore a date to create sessions again.");
    expect(saveButton.mock.calls[0][0].disabled).toBe(false);
  });
});
