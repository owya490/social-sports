import { EventId } from "@/interfaces/EventTypes";
import { RecurrenceDate, RecurrenceDateStatus, RecurrenceSchedule } from "@/interfaces/RecurringEventTypes";
import { ComponentProps } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { RecurringHubPastEvents } from "./RecurringHubPastEvents";
import { SeriesDateActionButton } from "./SeriesDateActionButton";
import { SeriesReadOnlyNotice } from "./SeriesReadOnlyNotice";
import { SeriesScheduleCalendar } from "./SeriesScheduleCalendar";

jest.mock("./SeriesDateActionButton", () => {
  const actual = jest.requireActual("./SeriesDateActionButton");
  return { SeriesDateActionButton: jest.fn(actual.SeriesDateActionButton) };
});

const actionButton = jest.mocked(SeriesDateActionButton);

const scheduled: RecurrenceDate = { status: RecurrenceDateStatus.SCHEDULED, eventId: null };
const cancelled: RecurrenceDate = { status: RecurrenceDateStatus.CANCELLED, eventId: null };

const schedule: RecurrenceSchedule = {
  dates: {
    "2027-02-22": { status: RecurrenceDateStatus.CREATED, eventId: "event-22" as EventId },
    "2027-03-01": { status: RecurrenceDateStatus.CREATED, eventId: "event-1" as EventId },
    "2027-03-02": cancelled,
    "2027-03-08": scheduled,
    "2027-03-15": cancelled,
    "2027-03-22": { status: RecurrenceDateStatus.CANCELLED, eventId: "event-22b" as EventId },
    "2027-03-29": scheduled,
  },
  startTime: "19:00",
  timeZone: "Australia/Sydney",
  createDaysBefore: 6,
  reservedSlots: [],
  version: 4,
  lastPattern: null,
};

describe("RecurringHubPastEvents", () => {
  it("lists created and cancelled dates and links only to created sessions", () => {
    const markup = renderToStaticMarkup(<RecurringHubPastEvents schedule={schedule} />);

    expect(markup).toContain('href="/organiser/v2/event/event-1"');
    expect(markup).toContain("22 March 2027");
    expect(markup).toContain("Cancelled");
    expect(markup).not.toContain("event-22b");
    expect(markup).not.toContain("8 March 2027");
  });
});

describe("SeriesScheduleCalendar", () => {
  const props: ComponentProps<typeof SeriesScheduleCalendar> = {
    schedule,
    sessions: [{ eventId: "event-1" as EventId, name: "Social badminton", start: new Date("2027-03-02T08:30:00Z") }],
    month: "2027-03",
    registrationDeadlineBeforeStartMs: 60 * 60 * 1000,
    // 10:00 on Wednesday 3 March 2027 in Sydney.
    now: new Date("2027-03-02T23:00:00Z"),
    onPrevMonth: jest.fn(),
    onNextMonth: jest.fn(),
    onToday: jest.fn(),
    onCancelDate: jest.fn(),
    onUndoCancelDate: jest.fn(),
    onDeleteSession: jest.fn(),
  };

  beforeEach(() => {
    jest.clearAllMocks();
  });

  function buttons() {
    return actionButton.mock.calls.map(([button]) => button);
  }

  it("shows each date of the month with its status next to its session", () => {
    const markup = renderToStaticMarkup(<SeriesScheduleCalendar {...props} />);

    expect(markup).toContain("March 2027");
    expect(markup).toContain("Starts 7:00 pm · Australia/Sydney");
    expect(markup).toContain('role="columnheader" aria-label="Mon"');
    expect(markup).toContain('aria-label="Monday 1 March 2027, Session, Moved to Tue 2 Mar"');
    expect(markup).toContain('aria-label="Monday 8 March 2027, Scheduled"');
    expect(markup).toContain('aria-label="Tuesday 2 March 2027, Cancelled"');
    expect(markup).toContain('aria-label="Monday 22 March 2027, Session deleted"');
    expect(markup).toContain('href="/organiser/v2/event/event-1"');
    expect(markup).toContain(">Moved to Tue 2 Mar</span></a>");
    expect(markup).toContain("Session · Social badminton · 7:30 pm · Moved to Tue 2 Mar");
    expect(markup).not.toContain("February");
  });

  it("offers cancel for scheduled dates, undo for future cancelled dates and delete for sessions", () => {
    renderToStaticMarkup(<SeriesScheduleCalendar {...props} />);

    expect(buttons().map(({ ariaLabel }) => ariaLabel)).toEqual([
      "Delete the session on Tuesday 2 March 2027",
      "Cancel Monday 8 March 2027",
      "Undo cancel for Monday 15 March 2027",
      "Cancel Monday 29 March 2027",
    ]);

    buttons()[1].onClick();
    buttons()[2].onClick();
    buttons()[0].onClick();

    expect(props.onCancelDate).toHaveBeenCalledWith("2027-03-08");
    expect(props.onUndoCancelDate).toHaveBeenCalledWith("2027-03-15");
    expect(props.onDeleteSession).toHaveBeenCalledWith("2027-03-01", "event-1");
  });

  it("shows an expired date as not created and offers no cancel action", () => {
    const expiredSchedule = { ...schedule, startTime: "10:30", dates: { "2027-03-03": scheduled } };
    const markup = renderToStaticMarkup(<SeriesScheduleCalendar {...props} schedule={expiredSchedule} />);

    expect(markup).toContain('aria-label="Wednesday 3 March 2027, Not created"');
    expect(actionButton).not.toHaveBeenCalled();
  });

  it("offers undo only for a cancelled date whose registration deadline is still ahead", () => {
    const cancelledSchedule = {
      ...schedule,
      startTime: "10:30",
      dates: { "2027-03-03": cancelled, "2027-03-04": cancelled },
    };
    const markup = renderToStaticMarkup(<SeriesScheduleCalendar {...props} schedule={cancelledSchedule} />);

    expect(markup).toContain('aria-label="Wednesday 3 March 2027, Cancelled"');
    expect(buttons().map(({ ariaLabel }) => ariaLabel)).toEqual(["Undo cancel for Thursday 4 March 2027"]);
  });

  it("offers no delete when the page does not handle it and no actions when read only", () => {
    renderToStaticMarkup(<SeriesScheduleCalendar {...props} onDeleteSession={undefined} />);
    expect(buttons().some(({ label }) => label === "Delete session")).toBe(false);

    jest.clearAllMocks();
    const markup = renderToStaticMarkup(<SeriesScheduleCalendar {...props} readOnly />);
    expect(actionButton).not.toHaveBeenCalled();
    expect(markup).toContain("Open session");
  });

  it("cannot restore a date that already started even if its registration deadline is later", () => {
    renderToStaticMarkup(
      <SeriesScheduleCalendar
        {...props}
        schedule={{ ...schedule, startTime: "09:30", dates: { "2027-03-03": cancelled } }}
        registrationDeadlineBeforeStartMs={-3 * 60 * 60 * 1000}
      />
    );
    expect(actionButton).not.toHaveBeenCalled();
  });

  it("shows an empty month", () => {
    const markup = renderToStaticMarkup(<SeriesScheduleCalendar {...props} month="2027-05" />);

    expect(markup).toContain("No series dates in May 2027.");
    expect(actionButton).not.toHaveBeenCalled();
  });
});

describe("SeriesReadOnlyNotice", () => {
  it("asks the organiser to refresh in a few minutes", () => {
    const onRefresh = jest.fn();
    const markup = renderToStaticMarkup(<SeriesReadOnlyNotice onRefresh={onRefresh} />);

    expect(markup).toContain('role="status"');
    expect(markup).toContain("Refresh the page in a few minutes.");
    SeriesReadOnlyNotice({ onRefresh }).props.children[2].props.onClick();
    expect(onRefresh).toHaveBeenCalledTimes(1);
  });
});
