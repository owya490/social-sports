import { EventId } from "@/interfaces/EventTypes";
import { RecurrenceDate, RecurrenceDateStatus, RecurrenceSchedule } from "@/interfaces/RecurringEventTypes";
import { Children, ComponentProps, isValidElement, ReactElement, ReactNode } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { RecurringHubPastEvents } from "./RecurringHubPastEvents";
import { SeriesDateActionButton } from "./SeriesDateActionButton";
import { SeriesReadOnlyNotice } from "./SeriesReadOnlyNotice";
import { SeriesRescheduleForm } from "./SeriesRescheduleForm";
import { SeriesScheduleCalendar } from "./SeriesScheduleCalendar";
import { ignoreSecondClick } from "./viewHelpers";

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
    jest.useFakeTimers({ now: new Date("2027-03-02T23:00:00Z") });
    const markup = renderToStaticMarkup(
      <RecurringHubPastEvents
        schedule={schedule}
        sessions={[{ eventId: "event-1" as EventId, name: "Social badminton", start: new Date("2027-03-02T08:30:00Z") }]}
        sessionDurationMs={60 * 60 * 1000}
        onOpenRecurrence={jest.fn()}
      />
    );
    jest.useRealTimers();

    const sessionLinks = markup.match(/<a [^>]*href="[^"]*\/event\/event-1(\?series=1)?"[^>]*>/g)!;
    expect(sessionLinks).toHaveLength(2);
    expect(sessionLinks.every((link) => link.includes('target="_blank"'))).toBe(true);
    expect(markup).toContain("22 March 2027");
    expect(markup).toContain(">Cancelled<");
    expect(markup).toContain(">Session deleted<");
    expect(markup).not.toContain("event-22b");
    expect(markup).not.toContain("8 March 2027");
    expect(markup.indexOf(">Upcoming<")).toBeLessThan(markup.indexOf(">Past<"));
    expect(markup.indexOf(">Past<")).toBeLessThan(markup.indexOf("Social badminton"));
    expect(markup.replace(/<[^>]*>/g, " ")).not.toContain("event-1");
  });
});

describe("SeriesScheduleCalendar", () => {
  const props: ComponentProps<typeof SeriesScheduleCalendar> = {
    schedule,
    sessions: [{ eventId: "event-1" as EventId, name: "Social badminton", start: new Date("2027-03-02T08:30:00Z") }],
    month: "2027-03",
    sessionDurationMs: 60 * 60 * 1000,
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
    expect(markup).toContain('aria-label="Tuesday 2 March 2027, Session, Moved from Mon 1 Mar, Cancelled"');
    expect(markup).toContain('aria-label="Monday 22 March 2027, Session deleted"');
    expect(markup).toContain('href="/organiser/v2/event/event-1?series=1"');
    expect(markup).toContain(">Moved to Tue 2 Mar</span></a>");
    expect(markup).toContain('aria-label="Moved to Tue 2 Mar, open the session on Tuesday 2 March 2027"');
    expect(markup).toMatch(/Moved<\/li>/);
    expect(markup).toContain("Session · Social badminton · 7:30 pm · Moved from Mon 1 Mar");
    expect(markup.match(/Open session/g)).toHaveLength(1);
    const sessionLinks = markup.match(/<a [^>]*href="\/organiser\/v2\/event\/[^>]*>/g)!;
    expect(sessionLinks.every((link) => link.includes('target="_blank"'))).toBe(true);
    expect(markup).not.toContain("February");
  });

  it("shows a moved session in its new month and keeps the original date for deletion", () => {
    const sessions = [{ ...props.sessions[0], start: new Date("2027-03-31T13:30:00Z") }];
    const markup = renderToStaticMarkup(<SeriesScheduleCalendar {...props} sessions={sessions} month="2027-04" />);

    expect(markup).toContain('aria-label="Thursday 1 April 2027, Session, Moved from Mon 1 Mar"');
    expect(markup).toContain('data-date="2027-04-01" data-kind="created"');
    expect(markup).toContain("Session · Social badminton · 12:30 am · Moved from Mon 1 Mar");
    expect(buttons().map(({ ariaLabel }) => ariaLabel)).toEqual(["Delete the session on Thursday 1 April 2027"]);
    buttons()[0].onClick();
    expect(props.onDeleteSession).toHaveBeenCalledWith("2027-03-01", "event-1");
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
    const expiredSchedule = { ...schedule, startTime: "09:00", dates: { "2027-03-03": scheduled } };
    const markup = renderToStaticMarkup(<SeriesScheduleCalendar {...props} schedule={expiredSchedule} />);

    expect(markup).toContain('aria-label="Wednesday 3 March 2027, Not created"');
    expect(actionButton).not.toHaveBeenCalled();
  });

  it("offers undo only for a cancelled date whose session has not ended", () => {
    const cancelledSchedule = {
      ...schedule,
      startTime: "09:00",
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

  it("offers create for Scheduled dates, and says why it is blocked", () => {
    const onCreateSession = jest.fn();
    const createProps = { ...props, onCreateSession };
    renderToStaticMarkup(<SeriesScheduleCalendar {...createProps} />);
    const create = () => buttons().filter(({ label }) => label !== "Delete session" && label.startsWith("Creat"));

    expect(create().map(({ ariaLabel }) => ariaLabel)).toEqual([
      "Create the session on Monday 8 March 2027 now",
      "Create the session on Monday 29 March 2027 now",
    ]);
    create()[0].onClick();
    expect(onCreateSession).toHaveBeenCalledWith("2027-03-08");

    jest.clearAllMocks();
    const markup = renderToStaticMarkup(
      <SeriesScheduleCalendar {...createProps} createBlockedReason="Save first." />
    );
    expect(markup).toContain(">Save first.</p>");
    expect(create()[0].disabled).toBe(true);

    jest.clearAllMocks();
    renderToStaticMarkup(<SeriesScheduleCalendar {...createProps} creatingDate="2027-03-08" />);
    expect(create()[0]).toMatchObject({ label: "Creating…", disabled: true });

    jest.clearAllMocks();
    renderToStaticMarkup(<SeriesScheduleCalendar {...createProps} readOnly />);
    expect(actionButton).not.toHaveBeenCalled();
  });

  it("offers a date change for Scheduled dates only, and not when read only", () => {
    const onMoveDate = jest.fn();
    renderToStaticMarkup(<SeriesScheduleCalendar {...props} onMoveDate={onMoveDate} />);
    const reschedule = () => buttons().filter(({ label }) => label === "Change date").map(({ ariaLabel }) => ariaLabel);

    expect(reschedule()).toEqual(["Change date for Monday 8 March 2027", "Change date for Monday 29 March 2027"]);

    jest.clearAllMocks();
    renderToStaticMarkup(<SeriesScheduleCalendar {...props} onMoveDate={onMoveDate} readOnly />);
    expect(actionButton).not.toHaveBeenCalled();
  });

  type Row = {
    open: boolean;
    focusButton: boolean;
    onOpen: () => void;
    onKeep: () => void;
    onMove: (newDate: string) => string | undefined;
  };

  function findRows(node: ReactNode): Row[] {
    return Children.toArray(node).flatMap((child) => {
      if (!isValidElement(child)) return [];
      const element = child as ReactElement<{ children?: ReactNode; reschedule?: Row }>;
      return [...(element.props.reschedule ? [element.props.reschedule] : []), ...findRows(element.props.children)];
    });
  }

  it("keeps the new date field open after a refusal, and then says where focus goes", () => {
    const react = jest.requireActual<typeof import("react")>("react");
    const state: unknown[] = [];
    let index = 0;
    jest.spyOn(react, "useState").mockImplementation(() => {
      const slot = index++;
      return [state[slot], (next: unknown) => void (state[slot] = next)];
    });
    jest.spyOn(react, "useCallback").mockImplementation((callback) => callback);
    const onMoveDate = jest.fn().mockReturnValueOnce("That date is in the past.");
    const row = () => {
      index = 0;
      return findRows(SeriesScheduleCalendar({ ...props, onMoveDate }))[0];
    };

    row().onOpen();
    expect(row().open).toBe(true);
    expect(row().onMove("2027-03-01")).toBe("That date is in the past.");
    expect(row().open).toBe(true);
    row().onKeep();
    expect(row()).toMatchObject({ open: false, focusButton: true });

    row().onOpen();
    expect(row().onMove("2027-03-29")).toBeUndefined();
    expect(onMoveDate).toHaveBeenLastCalledWith("2027-03-08", "2027-03-29");
    expect(row().open).toBe(false);
    // The second row is the new date.
    index = 0;
    expect(findRows(SeriesScheduleCalendar({ ...props, onMoveDate }))[1].focusButton).toBe(true);
    jest.restoreAllMocks();
  });

  it.each([
    ["the month changes", { month: "2027-04" }],
    ["the date leaves the draft", { schedule: { ...schedule, dates: { "2027-03-29": scheduled } } }],
  ])("closes the new date field when %s", (_case, change) => {
    const react = jest.requireActual<typeof import("react")>("react");
    const state: unknown[] = [];
    let index = 0;
    jest.spyOn(react, "useState").mockImplementation(() => {
      const slot = index++;
      return [state[slot], (next: unknown) => void (state[slot] = next)];
    });
    jest.spyOn(react, "useCallback").mockImplementation((callback) => callback);
    const render = (changed: Partial<typeof props> = {}) => {
      index = 0;
      return findRows(SeriesScheduleCalendar({ ...props, onMoveDate: jest.fn(), ...changed }));
    };

    render()[0].onOpen();
    render(change);

    expect(render()[0].open).toBe(false);
    jest.restoreAllMocks();
  });

  it("can restore a session in progress", () => {
    renderToStaticMarkup(
      <SeriesScheduleCalendar
        {...props}
        schedule={{ ...schedule, startTime: "09:30", dates: { "2027-03-03": cancelled } }}
      />
    );
    expect(buttons().map(({ ariaLabel }) => ariaLabel)).toEqual(["Undo cancel for Wednesday 3 March 2027"]);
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
    expect(markup).toContain("Refresh the page in a few minutes. If you still see this message, contact support.");
    SeriesReadOnlyNotice({ onRefresh }).props.children[2].props.onClick();
    expect(onRefresh).toHaveBeenCalledTimes(1);
  });
});

describe("SeriesRescheduleForm", () => {
  it("labels the field and the buttons for the date", () => {
    const markup = renderToStaticMarkup(
      <SeriesRescheduleForm date="2027-03-08" min="2027-03-03" disabled={false} onMove={jest.fn()} onKeep={jest.fn()} />
    );

    expect(markup).toContain('aria-label="Change date for Monday 8 March 2027"');
    expect(markup).toContain('aria-label="New date for Monday 8 March 2027"');
    expect(markup).toContain(">Change date</button>");
    expect(markup).toContain(">Keep date</button>");
  });

  it("tells the page what the field holds, and that it is empty when it closes", () => {
    const react = jest.requireActual<typeof import("react")>("react");
    jest.spyOn(react, "useState").mockImplementation(() => ["", jest.fn()]);
    let cleanup: unknown;
    jest.spyOn(react, "useEffect").mockImplementation((effect) => void (cleanup = effect()));
    const onTyped = jest.fn();
    const form = SeriesRescheduleForm({
      date: "2027-03-08", min: "2027-03-03", disabled: false, onTyped, onMove: jest.fn(), onKeep: jest.fn(),
    });
    jest.restoreAllMocks();
    const find = (node: ReactNode): ((event: unknown) => void) | undefined => Children.toArray(node).map((child) => {
      if (!isValidElement(child)) return undefined;
      const element = child as ReactElement<{ children?: ReactNode; type?: string; onChange?: (event: unknown) => void }>;
      return element.props.type === "date" ? element.props.onChange : find(element.props.children);
    }).find(Boolean);

    find(form)!({ target: { value: "2027-03-09" } });
    expect(onTyped).toHaveBeenLastCalledWith("2027-03-09");
    (cleanup as () => void)();
    expect(onTyped).toHaveBeenLastCalledWith("");
  });
});

describe("ignoreSecondClick", () => {
  function click(handle: ReturnType<typeof ignoreSecondClick>, at: {
    time: number; x?: number; y?: number; detail?: number; onRowButton?: boolean;
  }) {
    const { time, x = 10, y = 10, detail = 1, onRowButton = true } = at;
    const preventDefault = jest.fn();
    handle({
      detail, clientX: x, clientY: y, timeStamp: time, preventDefault, stopPropagation: jest.fn(),
      target: { closest: () => (onRowButton ? {} : null) },
    } as never);
    return preventDefault.mock.calls.length > 0;
  }

  it("ignores a second click or tap at the same place, also after a triple", () => {
    const handle = ignoreSecondClick();

    expect(click(handle, { time: 0 })).toBe(false);
    expect(click(handle, { time: 80, x: 14, detail: 2 })).toBe(true);
    expect(click(handle, { time: 160 })).toBe(true);
    expect(click(handle, { time: 600 })).toBe(false);
  });

  it.each([
    ["another button", { time: 80, y: 80 }],
    ["a later click", { time: 500 }],
    ["a keyboard click", { time: 80, detail: 0 }],
  ])("keeps %s", (_case, second) => {
    const handle = ignoreSecondClick();
    click(handle, { time: 0 });

    expect(click(handle, second)).toBe(false);
  });

  it("keeps repeated clicks outside the date rows, such as Next month", () => {
    const handle = ignoreSecondClick();
    click(handle, { time: 0, onRowButton: false });

    expect(click(handle, { time: 80, onRowButton: false })).toBe(false);
  });
});
