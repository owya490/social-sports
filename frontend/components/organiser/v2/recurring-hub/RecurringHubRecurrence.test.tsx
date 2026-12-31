import { Children, ComponentProps, EffectCallback, isValidElement, ReactElement, ReactNode } from "react";
import { AuthorizationError } from "@/interfaces/exceptions/AuthorizationError";
import { ValidationError } from "@/interfaces/exceptions/ValidationError";
import { holdLeave } from "@/components/organiser/leaveGuard";
import { DiscardChangesModal } from "@/components/organiser/v2/event-hub/EventHubPanel";
import { Timestamp } from "firebase/firestore";
import { EventHubGhostButton, EventHubPrimaryButton } from "@/components/organiser/v2/event-hub/EventHubStage";
import { EMPTY_RECURRENCE_TEMPLATE, Frequency, RecurrenceDateStatus } from "@/interfaces/RecurringEventTypes";
import { RecurringHubRecurrence } from "./RecurringHubRecurrence";
import { CreateSessionDialog } from "./CreateSessionDialog";
import { SeriesSaveDiff } from "./SeriesSaveDiff";
import { SeriesScheduleCalendar } from "./SeriesScheduleCalendar";

const push = jest.fn();
jest.mock("next/navigation", () => ({ useRouter: () => ({ push }) }));

type AnyElement = ReactElement<{
  children?: ReactNode;
  type?: string;
  checked?: boolean;
  tabIndex?: number;
  "aria-label"?: string;
  onClickCapture?: (event: unknown) => void;
  onBack: () => void;
  onConfirm: () => void;
  onUndoCancelDate: (date: string) => void;
  onMoveDate: (date: string, newDate: string) => string | undefined;
  onMoveDateTyped: (newDate: string) => void;
  onCreateSession: (date: string) => void;
  month: string;
  creatingDate?: string;
  createBlockedReason?: string;
  readOnly?: boolean;
  after: { dates: Record<string, { status: string }> };
  disabled?: boolean;
  schedule: { dates: Record<string, unknown> };
  onClick: () => void;
  role?: string;
  onSubmit: (event: { preventDefault: () => void }) => void;
  onChange: (event: { target: { value?: string; checked?: boolean } }) => void;
  onCancelDate: (date: string) => void;
}>;

function findAll(node: ReactNode, type: unknown): AnyElement[] {
  return Children.toArray(node).flatMap((child) => {
    if (!isValidElement(child)) return [];
    const element = child as AnyElement;
    return [...(element.type === type ? [element] : []), ...findAll(element.props.children, type)];
  });
}

// React 18 keeps the ref on the element, not in its props.
const refOf = (element: AnyElement) =>
  (element as unknown as { ref: (node: { focus: () => void }) => void }).ref;

describe("RecurringHubRecurrence draft", () => {
  const pattern = { frequency: Frequency.WEEKLY, startDate: "2099-03-06", endDate: "2099-03-13" };
  const props: ComponentProps<typeof RecurringHubRecurrence> = {
    template: {
      ...EMPTY_RECURRENCE_TEMPLATE,
      schedule: {
        dates: {},
        startTime: "19:00",
        timeZone: "Australia/Sydney",
        createDaysBefore: 1,
        reservedSlots: [],
        version: 1,
        lastPattern: pattern,
      },
    },
    sessions: [],
    sessionStarts: new Map(),
    capacity: 10,
    readOnly: false,
    onSave: jest.fn(),
    onCreateSession: jest.fn(),
    onMonthChange: jest.fn(),
    onUnsavedChange: jest.fn(),
    onDateFocused: jest.fn(),
  };

  // Calls the component as a function, with state that lasts between calls.
  function mount(overrides: Partial<typeof props> = {}) {
    // As React does: an effect runs again only when its inputs change, after its cleanup.
    const effects: { deps: string; cleanup: ReturnType<EffectCallback> }[] = [];
    let effectIndex = 0;
    jest.spyOn(jest.requireActual<typeof import("react")>("react"), "useEffect")
      .mockImplementation((effect, deps) => {
        const slot = effectIndex++;
        const key = JSON.stringify(deps);
        if (effects[slot]?.deps === key) return;
        effects[slot]?.cleanup?.();
        effects[slot] = { deps: key, cleanup: effect() };
      });
    const state: unknown[] = [];
    let index = 0;
    jest.spyOn(jest.requireActual<typeof import("react")>("react"), "useState")
      .mockImplementation((initial?: unknown) => {
        const slot = index++;
        if (!(slot in state)) state[slot] = typeof initial === "function" ? initial() : initial;
        return [state[slot], (next: unknown) => {
          state[slot] = typeof next === "function" ? next(state[slot]) : next;
        }];
      });
    const render = () => {
      index = 0;
      effectIndex = 0;
      return RecurringHubRecurrence({ ...props, ...overrides });
    };
    return {
      render,
      apply: () => findAll(render(), "form")[0].props.onSubmit({ preventDefault: () => {} }),
      setStartDate: (value: string) =>
        findAll(render(), "input").filter((input) => input.props.type === "date")[0].props.onChange({ target: { value } }),
      calendar: () => findAll(render(), SeriesScheduleCalendar)[0].props,
      createDialog: () => findAll(render(), CreateSessionDialog)[0].props as unknown as ComponentProps<typeof CreateSessionDialog>,
      setEndDate: (value: string) =>
        findAll(render(), "input").filter((input) => input.props.type === "date")[1].props.onChange({ target: { value } }),
    };
  }

  // A saved pattern that ends before the first date, so "Update dates" adds 6 and 13 March.
  const earlier = () => ({
    ...props.template,
    schedule: { ...props.template.schedule, lastPattern: { ...pattern, startDate: "2099-02-27", endDate: "2099-02-27" } },
  });

  const addListener = jest.fn();
  const removeListener = jest.fn();
  const addClickListener = jest.fn();
  const removeClickListener = jest.fn();
  const page = "https://site.test/organiser/v2/event/recurring-events/series-1";
  beforeEach(() => {
    jest.clearAllMocks();
    Object.assign(global, {
      window: { addEventListener: addListener, removeEventListener: removeListener, location: new URL(page) },
      document: {
        addEventListener: addClickListener,
        removeEventListener: removeClickListener,
        activeElement: null,
        body: null,
      },
    });
  });
  afterEach(() => {
    jest.restoreAllMocks();
    Reflect.deleteProperty(global, "window");
    Reflect.deleteProperty(global, "document");
  });

  function click(attributes: Record<string, string>, event: Partial<MouseEvent> = {}) {
    const link = {
      getAttribute: (name: string) => attributes[name] ?? null,
      hasAttribute: (name: string) => name in attributes,
    };
    const preventDefault = jest.fn();
    addClickListener.mock.calls.at(-1)?.[1]({
      button: 0,
      target: { closest: () => link },
      preventDefault,
      ...event,
    });
    return preventDefault;
  }

  it("discards every unsaved edit, including removed dates", () => {
    const { render, apply, calendar, setEndDate } = mount({ template: earlier() });
    const discard = () => findAll(render(), EventHubGhostButton)
      .find((button) => button.props.children === "Discard changes");
    expect(discard()).toBeUndefined();

    setEndDate("2099-03-20");
    const button = discard()!;
    expect(props.onUnsavedChange).toHaveBeenLastCalledWith(true);
    button.props.onClick();
    expect(discard()).toBeUndefined();
    expect(props.onUnsavedChange).toHaveBeenLastCalledWith(false);

    setEndDate("2099-03-13");
    apply();
    calendar().onCancelDate("2099-03-13");
    findAll(render(), "input").find((input) => input.props.type === "checkbox")!
      .props.onChange({ target: { checked: true } });
    discard()!.props.onClick();
    expect(calendar().schedule.dates).toEqual({});
    expect(findAll(render(), "input").find((input) => input.props.type === "checkbox")!.props.checked).toBe(false);

    setEndDate("2099-03-13");
    apply();
    expect(Object.keys(calendar().schedule.dates)).toEqual(["2099-03-06", "2099-03-13"]);
  });

  const { SCHEDULED, CREATED, CANCELLED } = RecurrenceDateStatus;

  // The added dates are in 2099, within two years of this clock.
  const inJanuary2099 = () => jest.useFakeTimers({ now: new Date("2099-01-01T00:00:00Z"), doNotFake: ["setImmediate"] });
  afterEach(() => jest.useRealTimers());

  // Types a date in the "Add date" field and submits its form.
  function addable(overrides: Partial<typeof props> = {}) {
    inJanuary2099();
    const page = mount(overrides);
    const field = () => findAll(page.render(), "input").filter((input) => input.props.type === "date")[2];
    return {
      ...page,
      field: () => (field().props as { value?: string }).value,
      note: () => findAll(page.render(), "p").filter((p) => p.props.role === "status")
        .flatMap((p) => findAll(p.props.children, "span"))[0]?.props.children,
      add: (value: string) => {
        field().props.onChange({ target: { value } });
        findAll(page.render(), "form")[1].props.onSubmit({ preventDefault: () => {} });
      },
    };
  }

  const withDates = (dates: Record<string, { status: RecurrenceDateStatus; eventId: never }>) =>
    ({ ...props.template, schedule: { ...props.template.schedule, version: 4, dates } });
  const date = (status: RecurrenceDateStatus, eventId: string | null = null) =>
    ({ status, eventId: eventId as never });

  it("adds one date to the draft and sends it with the other dates", async () => {
    const onSave = jest.fn().mockResolvedValue(undefined);
    const onMonthChange = jest.fn();
    const { render, calendar, add, field, note } = addable({
      onSave,
      onMonthChange,
      template: withDates({ "2099-03-06": date(SCHEDULED), "2099-03-13": date(CANCELLED) }),
    });

    add("2099-04-04");

    expect(calendar().schedule.dates).toEqual({
      "2099-03-06": date(SCHEDULED),
      "2099-03-13": date(CANCELLED),
      "2099-04-04": date(SCHEDULED),
    });
    expect(onMonthChange).toHaveBeenLastCalledWith("2099-04");
    expect(note()).toBe("Added Saturday 4 April 2099. It is not saved yet.");
    expect(field()).toBe("");
    expect(onSave).not.toHaveBeenCalled();

    findAll(render(), EventHubPrimaryButton)[0].props.onClick();
    findAll(render(), SeriesSaveDiff)[0].props.onConfirm();
    await new Promise(setImmediate);

    expect(onSave).toHaveBeenCalledWith(4, expect.objectContaining({
      scheduledDates: ["2099-03-06", "2099-04-04"],
      cancelDates: [],
      restoreDates: [],
      pattern: undefined,
      startTime: undefined,
    }));
  });

  it("removes an added date in one step, and can add it again", () => {
    const { render, calendar, add, note } = addable({ template: withDates({ "2099-03-06": date(SCHEDULED) }) });

    add("2099-03-07");
    calendar().onCancelDate("2099-03-07");

    expect(Object.keys(calendar().schedule.dates)).toEqual(["2099-03-06"]);
    expect(note()).toBeUndefined();
    expect(findAll(render(), EventHubPrimaryButton)[0].props.disabled).toBe(true);
    add("2099-03-07");
    expect(calendar().schedule.dates).toHaveProperty("2099-03-07");
  });

  it("restores a cancelled date as Undo cancel does", async () => {
    const onSave = jest.fn().mockResolvedValue(undefined);
    const { render, add, note } = addable({ onSave, template: withDates({ "2099-03-13": date(CANCELLED) }) });

    add("2099-03-13");
    expect(note()).toBe("Restored Friday 13 March 2099. It is not saved yet.");
    findAll(render(), EventHubPrimaryButton)[0].props.onClick();
    findAll(render(), SeriesSaveDiff)[0].props.onConfirm();
    await new Promise(setImmediate);

    expect(onSave).toHaveBeenCalledWith(4, expect.objectContaining({
      scheduledDates: undefined,
      restoreDates: ["2099-03-13"],
    }));
  });

  // 22:00 on Friday 6 March 2099 in Sydney, after that day's session.
  const evening = new Date("2099-03-06T11:00:00Z");
  const fullSeries = Object.fromEntries(Array.from({ length: 99 }, (_, index) =>
    [new Date(Date.UTC(2100, 0, 1 + index)).toISOString().slice(0, 10), date(SCHEDULED)]));

  it.each([
    ["an empty field", "", "Choose a valid date."],
    ["a date that does not exist", "2099-02-30", "Choose a valid date."],
    ["a past date", "2099-03-05", "That date is in the past."],
    ["a date more than two years ahead", "2101-03-07", "Choose a date no later than Sunday 6 March 2101."],
    ["the last date that the field takes", "9999-12-31", "Choose a date no later than Sunday 6 March 2101."],
    ["today after the session", "2099-03-06", "The session time on that date has passed."],
    ["a scheduled date", "2099-03-13", "That date is already in the series."],
    ["a date with a session", "2099-03-20", "That date is already in the series."],
    ["a deleted session", "2099-03-27", "The session on that date was deleted, so you cannot add that date again."],
    ["the day of a moved session", "2099-03-21", "A moved session already starts at that time."],
  ])("does not add %s", (_case, value, message) => {
    const dates = {
      "2099-03-13": date(SCHEDULED),
      "2099-03-20": date(CREATED, "moved"),
      "2099-03-27": date(CANCELLED, "deleted"),
    };
    const { calendar, add, note } = addable({
      template: withDates(dates),
      // Saturday 21 March 2099 at 19:00 in Sydney.
      sessionStarts: new Map([["moved" as never, new Date("2099-03-21T08:00:00Z")]]),
    });

    jest.setSystemTime(evening);
    add(value);

    expect(note()).toBe(message);
    expect(calendar().schedule.dates).toEqual(dates);
  });

  it("does not add more than 99 scheduled dates", () => {
    const { calendar, add, note } = addable({ template: withDates(fullSeries) });

    add("2099-03-06");

    expect(note()).toBe("A series cannot have more than 99 scheduled dates.");
    expect(Object.keys(calendar().schedule.dates)).toHaveLength(99);
  });

  it("says which added and restored dates Update dates removed", () => {
    const template = withDates({ "2099-03-06": date(SCHEDULED), "2099-03-27": date(CANCELLED) });
    // A converted series has no saved pattern, so "Update dates" cannot know which dates the organiser added.
    const { apply, add, note, calendar, setStartDate, setEndDate } = addable({
      template: { ...template, schedule: { ...template.schedule, lastPattern: null as never } },
    });

    setStartDate("2099-03-06");
    setEndDate("2099-03-13");
    apply();
    expect(note()).toBeUndefined();
    add("2099-03-07");
    apply();
    expect(note()).toBe('"Update dates" removed Saturday 7 March 2099. Add it again if you need it.');

    ["2099-04-01", "2099-04-02", "2099-04-03"].forEach(add);
    calendar().onUndoCancelDate("2099-03-27");
    setEndDate("2099-03-20");
    apply();
    expect(note()).toBe('"Update dates" removed 4 dates: Friday 27 March 2099, Wednesday 1 April 2099, ' +
      "Thursday 2 April 2099 and 1 more. Add them again if you need them.");
  });

  const movable = () => ({
    "2099-03-06": date(SCHEDULED),
    "2099-03-13": date(SCHEDULED),
    "2099-03-27": date(CANCELLED),
  });

  // Schedules as the server keeps them, loaded again after a save.
  const saved = (dates: Record<string, ReturnType<typeof date>>, endDate: string) => {
    const template = withDates(dates);
    return { ...template, schedule: { ...template.schedule, lastPattern: { ...pattern, endDate } } };
  };

  async function reviewAndSave(render: () => ReactNode) {
    findAll(render(), EventHubPrimaryButton)[0].props.onClick();
    findAll(render(), SeriesSaveDiff)[0].props.onConfirm();
    await new Promise(setImmediate);
  }

  it("moves a date, and saves the same request as cancel then add", async () => {
    const moveSave = jest.fn().mockResolvedValue(undefined);
    const onMonthChange = jest.fn();
    const moved = addable({ onSave: moveSave, onMonthChange, template: withDates(movable()) });

    expect(moved.calendar().onMoveDate("2099-03-06", "2099-04-04")).toBeUndefined();

    expect(moved.calendar().schedule.dates).toEqual({
      ...movable(),
      "2099-03-06": date(CANCELLED),
      "2099-04-04": date(SCHEDULED),
    });
    expect(onMonthChange).toHaveBeenLastCalledWith("2099-04");
    expect(moved.note()).toBe("Changed the date from Friday 6 March 2099 to Saturday 4 April 2099. It is not saved yet.");
    await reviewAndSave(moved.render);

    const manualSave = jest.fn().mockResolvedValue(undefined);
    jest.restoreAllMocks();
    const manual = addable({ onSave: manualSave, template: withDates(movable()) });
    manual.calendar().onCancelDate("2099-03-06");
    manual.add("2099-04-04");
    await reviewAndSave(manual.render);

    expect(moveSave.mock.calls).toEqual(manualSave.mock.calls);
    expect(moveSave).toHaveBeenCalledWith(4, {
      scheduledDates: ["2099-03-13", "2099-04-04"],
      cancelDates: ["2099-03-06"],
      restoreDates: [],
      recurrenceEnabled: true,
    });
  });

  it("moves to a cancelled date by restoring it, and back again", async () => {
    const onSave = jest.fn().mockResolvedValue(undefined);
    const { render, calendar, note } = addable({ onSave, template: withDates(movable()) });

    calendar().onMoveDate("2099-03-06", "2099-03-27");
    await reviewAndSave(render);
    expect(onSave).toHaveBeenCalledWith(4, expect.objectContaining({
      scheduledDates: undefined,
      cancelDates: ["2099-03-06"],
      restoreDates: ["2099-03-27"],
    }));

    calendar().onMoveDate("2099-03-27", "2099-03-06");
    expect(note()).toBe("Changed the date from Friday 27 March 2099 to Friday 6 March 2099.");
    expect(calendar().schedule.dates).toEqual(movable());
  });

  it.each([
    ["the same day", "2099-03-06", "That date is already in the series."],
    ["another date of the series", "2099-03-13", "That date is already in the series."],
    ["a date with a session", "2099-03-20", "That date is already in the series."],
    ["a deleted session", "2099-03-21", "The session on that date was deleted, so you cannot add that date again."],
    ["a past date", "2098-12-31", "That date is in the past."],
    ["a date more than two years ahead", "2101-01-02", "Choose a date no later than Saturday 1 January 2101."],
    ["the day of a moved session", "2099-03-28", "A moved session already starts at that time."],
    ["an empty field", "", "Choose a valid date."],
  ])("keeps the old date when a move to %s is refused", (_case, value, message) => {
    const dates = {
      ...movable(),
      "2099-03-20": date(CREATED, "moved"),
      "2099-03-21": date(CANCELLED, "deleted"),
    };
    const { render, calendar, note } = addable({
      template: withDates(dates),
      // Saturday 28 March 2099 at 19:00 in Sydney.
      sessionStarts: new Map([["moved" as never, new Date("2099-03-28T08:00:00Z")]]),
    });

    expect(calendar().onMoveDate("2099-03-06", value)).toBe(message);

    expect(calendar().schedule.dates).toEqual(dates);
    expect(note()).toBeUndefined();
    expect(findAll(render(), EventHubPrimaryButton)[0].props.disabled).toBe(true);
  });

  it("moves a date in a series with 99 scheduled dates", () => {
    const { calendar, add, note } = addable({ template: withDates(fullSeries) });

    expect(calendar().onMoveDate("2100-01-01", "2099-03-06")).toBeUndefined();

    const statuses = Object.values(calendar().schedule.dates).map((value) => (value as { status: string }).status);
    expect(statuses.filter((status) => status === SCHEDULED)).toHaveLength(99);
    add("2099-03-07");
    expect(note()).toBe("A series cannot have more than 99 scheduled dates.");
  });

  it("moves an added date again before the save, and Update dates keeps the new dates only", async () => {
    const onSave = jest.fn().mockResolvedValue(undefined);
    const { render, apply, calendar, add, note } = addable({ onSave, template: withDates(movable()) });

    add("2099-04-04");
    calendar().onMoveDate("2099-04-04", "2099-04-05");
    expect(calendar().schedule.dates).not.toHaveProperty("2099-04-04");
    calendar().onMoveDate("2099-03-06", "2099-03-07");
    apply();

    expect(note()).toBe("Your 2 extra dates stay in the series: Saturday 7 March 2099, Sunday 5 April 2099. " +
      'Use "Cancel date" to remove one.');
    expect(calendar().schedule.dates).toEqual({
      ...movable(),
      "2099-03-06": date(CANCELLED),
      "2099-03-07": date(SCHEDULED),
      "2099-04-05": date(SCHEDULED),
    });
    await reviewAndSave(render);
    expect(onSave).toHaveBeenCalledWith(4, expect.objectContaining({
      scheduledDates: ["2099-03-13", "2099-03-07", "2099-04-05"],
      cancelDates: ["2099-03-06"],
      restoreDates: [],
    }));
  });

  it("does not lose a date typed in a \"Change date\" field", () => {
    const { render, calendar } = addable({ template: withDates(movable()) });
    const key = () => findAll(render(), SeriesScheduleCalendar)[0].key;
    const before = key();

    calendar().onMoveDateTyped("2099-04-04");

    expect(props.onUnsavedChange).toHaveBeenLastCalledWith(false);
    const review = findAll(render(), EventHubPrimaryButton)[0].props;
    expect(review.disabled).toBe(false);
    expect(props.onUnsavedChange).toHaveBeenLastCalledWith(true);
    review.onClick();
    expect(findAll(render(), "p").map((p) => p.props.children)).toContain('Select "Change date", or clear the date.');
    expect(findAll(render(), SeriesSaveDiff)).toHaveLength(0);

    // A new calendar closes the field.
    findAll(render(), EventHubGhostButton)
      .find((button) => button.props.children === "Discard changes")!.props.onClick();
    expect(key()).not.toBe(before);
    expect(findAll(render(), EventHubPrimaryButton)[0].props.disabled).toBe(true);
  });

  it("leaves no mark for a date that was changed and then changed back", () => {
    const { apply, calendar, setEndDate } = addable({
      template: saved({ "2099-03-06": date(SCHEDULED), "2099-03-13": date(SCHEDULED) }, "2099-03-13"),
    });

    calendar().onMoveDate("2099-03-13", "2099-03-20");
    calendar().onMoveDate("2099-03-20", "2099-03-13");
    expect(calendar().schedule.dates).toEqual({ "2099-03-06": date(SCHEDULED), "2099-03-13": date(SCHEDULED) });
    setEndDate("2099-03-27");
    apply();

    expect(Object.keys(calendar().schedule.dates).sort())
      .toEqual(["2099-03-06", "2099-03-13", "2099-03-20", "2099-03-27"]);
  });

  // Saves, then loads the dates as the server keeps them.
  async function saveAndReload(page: ReturnType<typeof addable>, onSave: jest.Mock, endDate: string) {
    await reviewAndSave(page.render);
    const request = onSave.mock.calls.at(-1)![1] as { cancelDates: string[] };
    const dates = Object.fromEntries(Object.entries(page.calendar().schedule.dates)
      .map(([key, value]) => [key, value as ReturnType<typeof date>]));
    expect(request.cancelDates.every((key) => dates[key].status === CANCELLED)).toBe(true);
    jest.restoreAllMocks();
    return addable({ template: saved(dates, endDate) });
  }

  const scheduledIn = (page: ReturnType<typeof addable>) => Object.entries(page.calendar().schedule.dates)
    .filter(([, entry]) => (entry as ReturnType<typeof date>).status === SCHEDULED).map(([key]) => key).sort();

  it("keeps a changed date, and not the old one, on \"Update dates\" after a save", async () => {
    const onSave = jest.fn().mockResolvedValue(undefined);
    const first = addable({
      onSave,
      template: { ...saved({ "2099-03-06": date(SCHEDULED), "2099-03-13": date(SCHEDULED) }, "2099-03-13") },
    });
    first.calendar().onMoveDate("2099-03-13", "2099-03-14");

    const second = await saveAndReload(first, onSave, "2099-03-13");
    second.setEndDate("2099-03-27");
    second.apply();

    expect(scheduledIn(second)).toEqual(["2099-03-06", "2099-03-14", "2099-03-20", "2099-03-27"]);
    expect(second.calendar().schedule.dates["2099-03-13"]).toEqual(date(CANCELLED));
  });

  it("does not bring back a date of a new pattern that was changed before the save", async () => {
    const onSave = jest.fn().mockResolvedValue(undefined);
    const first = addable({ onSave, template: saved({ "2099-03-06": date(SCHEDULED) }, "2099-03-06") });
    first.setEndDate("2099-03-20");
    first.apply();
    first.calendar().onMoveDate("2099-03-13", "2099-03-14");

    const second = await saveAndReload(first, onSave, "2099-03-20");
    second.setEndDate("2099-03-27");
    second.apply();

    expect(scheduledIn(second)).toEqual(["2099-03-06", "2099-03-14", "2099-03-20", "2099-03-27"]);
    expect(second.calendar().schedule.dates).not.toHaveProperty("2099-03-13");
  });

  it("gives both dates on Undo cancel after a move", async () => {
    const onSave = jest.fn().mockResolvedValue(undefined);
    const { render, calendar } = addable({ onSave, template: withDates(movable()) });

    calendar().onMoveDate("2099-03-06", "2099-04-04");
    calendar().onUndoCancelDate("2099-03-06");
    await reviewAndSave(render);

    expect(onSave).toHaveBeenCalledWith(4, expect.objectContaining({
      scheduledDates: ["2099-03-06", "2099-03-13", "2099-04-04"],
      cancelDates: [],
      restoreDates: [],
    }));
  });

  it("keeps added and moved dates when the pattern changes, and does not bring back left-out dates", () => {
    const { apply, add, note, calendar, setStartDate, setEndDate } = addable({
      // 13 March was left out, and 7 March was added before.
      template: {
        ...withDates({ "2099-03-06": date(SCHEDULED), "2099-03-07": date(SCHEDULED), "2099-03-20": date(SCHEDULED) }),
        schedule: {
          ...withDates({ "2099-03-06": date(SCHEDULED), "2099-03-07": date(SCHEDULED), "2099-03-20": date(SCHEDULED) })
            .schedule,
          lastPattern: { ...pattern, endDate: "2099-03-20" },
        },
      },
    });

    calendar().onCancelDate("2099-03-20");
    add("2099-03-21");
    setEndDate("2099-03-27");
    apply();
    expect(note()).toBe("Your 2 extra dates stay in the series: Saturday 7 March 2099, Saturday 21 March 2099. " +
      'Use "Cancel date" to remove one. Friday 13 March 2099 stays out of the series, because it was removed before. ' +
      'Use "Add date" to add it.');
    apply();

    const scheduled = () => Object.entries(calendar().schedule.dates)
      .filter(([, entry]) => (entry as { status: RecurrenceDateStatus }).status === SCHEDULED).map(([key]) => key).sort();
    expect(scheduled()).toEqual(["2099-03-06", "2099-03-07", "2099-03-21", "2099-03-27"]);

    // A new weekday, applied twice in one draft.
    setStartDate("2099-03-08");
    setEndDate("2099-03-22");
    apply();
    apply();
    expect(scheduled()).toEqual(["2099-03-07", "2099-03-08", "2099-03-15", "2099-03-21", "2099-03-22"]);
  });

  it.each([
    ["a moved date stays and its old date stays cancelled",
      { "2099-03-06": date(SCHEDULED), "2099-03-13": date(CANCELLED), "2099-03-14": date(SCHEDULED) }, "2099-03-13",
      ["2099-03-06", "2099-03-14", "2099-03-20", "2099-03-27"]],
    ["a new date that was cancelled before the save does not come back",
      { "2099-03-06": date(SCHEDULED), "2099-03-14": date(SCHEDULED) }, "2099-03-13",
      ["2099-03-06", "2099-03-14", "2099-03-20", "2099-03-27"]],
  ])("after a save, %s", (_case, dates, endDate, expected) => {
    const { apply, calendar, setEndDate } = addable({ template: saved(dates, endDate) });
    setEndDate("2099-03-27");
    apply();

    expect(Object.entries(calendar().schedule.dates)
      .filter(([, entry]) => (entry as ReturnType<typeof date>).status === SCHEDULED).map(([key]) => key).sort())
      .toEqual(expected);
  });

  it("does not call a left-out date extra after the organiser adds it again", () => {
    const { apply, add, note, setEndDate } = addable({ template: saved({ "2099-03-06": date(SCHEDULED) }, "2099-03-13") });
    add("2099-03-13");
    setEndDate("2099-03-20");
    apply();

    expect(note()).toBeUndefined();
  });

  it("names a saved extra date that it removes from a monthly series near a month end", () => {
    const template = saved({ "2099-05-01": date(SCHEDULED), "2099-05-15": date(SCHEDULED) }, "2099-05-01");
    const { apply, note, setEndDate } = addable({
      template: {
        ...template,
        schedule: {
          ...template.schedule,
          lastPattern: { startDate: "2099-05-01", endDate: "2099-05-01", frequency: Frequency.MONTHLY },
        },
      },
    });
    setEndDate("2099-06-01");
    apply();

    expect(note()).toBe('"Update dates" removed Friday 15 May 2099. Add it again if you need it.');
  });

  it("leaves no mark for a date that was added and cancelled in the same draft", () => {
    const { apply, add, calendar, setEndDate } = addable({ template: saved({ "2099-03-06": date(SCHEDULED) }, "2099-03-06") });
    add("2099-03-20");
    calendar().onCancelDate("2099-03-20");
    setEndDate("2099-03-20");
    apply();

    expect(Object.keys(calendar().schedule.dates).sort()).toEqual(["2099-03-06", "2099-03-13", "2099-03-20"]);
  });

  it("ignores the second click of a double on Review changes, which can be on Save schedule", () => {
    const { render, add } = addable({ template: withDates({ "2099-03-06": date(SCHEDULED) }) });
    add("2099-03-07");
    const click = (label: string, timeStamp: number) => {
      const view = findAll(render(), "div").find((div) => div.props["aria-label"] === label)!;
      const preventDefault = jest.fn();
      view.props.onClickCapture!({
        detail: 1, clientX: 10, clientY: 10, timeStamp, preventDefault, stopPropagation: jest.fn(),
        target: { closest: () => ({}) },
      });
      return preventDefault.mock.calls.length > 0;
    };

    expect(click("Schedule", 0)).toBe(false);
    findAll(render(), EventHubPrimaryButton)[0].props.onClick();
    expect(click("Review changes", 80)).toBe(true);
    expect(click("Review changes", 600)).toBe(false);
  });

  it("does not lose a typed date that was not added", () => {
    const { render, field } = addable({ template: withDates({ "2099-03-06": date(SCHEDULED) }) });
    findAll(render(), "input").filter((input) => input.props.type === "date")[2]
      .props.onChange({ target: { value: "2099-03-07" } });

    const review = findAll(render(), EventHubPrimaryButton)[0].props;
    expect(review.disabled).toBe(false);
    review.onClick();
    expect(findAll(render(), "p").map((p) => p.props.children)).toContain('Select "Add date", or clear the date.');
    expect(findAll(render(), SeriesSaveDiff)).toHaveLength(0);
    expect(field()).toBe("2099-03-07");
  });

  it("leaves out a removed new date when the pattern is applied again", () => {
    const { apply, calendar, setEndDate } = mount({ template: earlier() });
    setEndDate("2099-03-13");
    apply();
    calendar().onCancelDate("2099-03-13");
    setEndDate("2099-03-20");
    apply();

    expect(Object.keys(calendar().schedule.dates)).toEqual(["2099-03-06", "2099-03-20"]);
  });

  it("moves focus to the new view on review and back", () => {
    const { render, apply } = mount();
    const view = () => findAll(render(), "div").find((div) => div.props.tabIndex === -1)!;
    const focus = jest.fn();
    apply();
    const edit = view();
    findAll(render(), EventHubPrimaryButton)[0].props.onClick();
    const review = view();
    refOf(review)({ focus });

    expect(focus).toHaveBeenCalled();
    expect([edit.key, review.key]).toEqual([".$edit", ".$review"]);
    findAll(render(), SeriesSaveDiff)[0].props.onBack();
    expect(refOf(view())).toBe(refOf(edit));
  });

  it("has nothing to review when an edit is typed back", () => {
    const { render } = mount();
    const type = (value: number) => findAll(render(), "input").find((input) => input.props.type === "number")!
      .props.onChange({ target: { valueAsNumber: value } as never });
    const review = () => findAll(render(), EventHubPrimaryButton)[0].props.disabled;

    type(2);
    expect(review()).toBe(false);
    type(1);
    expect(review()).toBe(true);
  });

  it("warns before the page unloads only while there are unsaved edits", () => {
    const { render, setEndDate } = mount();
    render();
    expect(addListener).not.toHaveBeenCalled();

    setEndDate("2099-03-20");
    render();
    expect(addListener).toHaveBeenCalledWith("beforeunload", expect.any(Function));
    const handler = addListener.mock.calls[0][1];
    const event = { preventDefault: jest.fn() };
    handler(event);
    expect(event.preventDefault).toHaveBeenCalled();

    findAll(render(), EventHubGhostButton)
      .find((button) => button.props.children === "Discard changes")!.props.onClick();
    render();
    expect(removeListener).toHaveBeenCalledWith("beforeunload", handler);
  });

  const series = "/organiser/v2/event/recurring-events";

  it("lets a link click through while nothing is unsaved", () => {
    const { render } = mount();
    render();

    expect(addClickListener).not.toHaveBeenCalled();
    expect(holdLeave(series)).toBe(false);
  });

  it("asks before a link leaves unsaved edits, then keeps or discards them", () => {
    const { render, setEndDate } = mount();
    const dialog = () => findAll(render(), DiscardChangesModal)[0].props as unknown as
      ComponentProps<typeof DiscardChangesModal>;
    setEndDate("2099-03-20");
    render();

    expect(click({ href: series })).toHaveBeenCalled();
    expect(dialog().isOpen).toBe(true);
    dialog().onKeepEditing();
    expect(dialog().isOpen).toBe(false);
    expect(findAll(render(), "input").filter((input) => input.props.type === "date")[1].props)
      .toHaveProperty("value", "2099-03-20");
    expect(push).not.toHaveBeenCalled();

    expect(holdLeave(series)).toBe(true);
    dialog().onDiscard();
    expect(push).toHaveBeenCalledWith(series);
    render();
    expect(dialog().isOpen).toBe(false);
    expect(removeClickListener).toHaveBeenCalled();
    expect(holdLeave(series)).toBe(false);
  });

  it("does not ask while a save runs, and still warns before unload", () => {
    const { render, calendar } = mount({
      onSave: jest.fn(() => new Promise<void>(() => {})),
      template: savedDate,
    });
    calendar().onCancelDate("2099-03-06");
    findAll(render(), EventHubPrimaryButton)[0].props.onClick();
    findAll(render(), SeriesSaveDiff)[0].props.onConfirm();
    render();

    expect(click({ href: series })).not.toHaveBeenCalled();
    expect(holdLeave(series)).toBe(false);
    expect(addListener.mock.calls.length).toBeGreaterThan(removeListener.mock.calls.length);
  });

  it("closes the review page when the changes are discarded to leave", () => {
    const { render, calendar } = mount({ template: savedDate });
    calendar().onCancelDate("2099-03-06");
    findAll(render(), EventHubPrimaryButton)[0].props.onClick();
    render();
    expect(holdLeave(series)).toBe(true);
    (findAll(render(), DiscardChangesModal)[0].props as unknown as ComponentProps<typeof DiscardChangesModal>)
      .onDiscard();

    expect(findAll(render(), SeriesSaveDiff)).toHaveLength(0);
  });

  it.each([
    ["a link that asks by itself", { href: series, "data-asks-leave": "" }, {}],
    ["a modified click", { href: series }, { metaKey: true }],
    ["a middle click", { href: series }, { button: 1 }],
    ["a new tab", { href: series, target: "_blank" }, {}],
    ["a download", { href: series, download: "" }, {}],
    ["the same page", { href: `${page}#dates` }, {}],
    ["another site, where the browser warns", { href: "https://other.test/" }, {}],
  ])("does not ask for %s", (_case, attributes, event) => {
    const { render, setEndDate } = mount();
    setEndDate("2099-03-20");
    render();

    expect(click(attributes, event)).not.toHaveBeenCalled();
  });

  it("shows the unsaved bar only while there are unsaved edits that can be saved", () => {
    const bar = (view: ReturnType<typeof mount>) =>
      findAll(view.render(), "p").some((p) => p.props.children === "Not saved yet");
    const editable = mount();
    expect(bar(editable)).toBe(false);
    editable.setEndDate("2099-03-20");
    expect(bar(editable)).toBe(true);

    const readOnly = mount({ readOnly: true });
    readOnly.setEndDate("2099-03-20");
    expect(bar(readOnly)).toBe(false);
  });

  it("does not warn when the page is read-only", () => {
    const { render, setEndDate } = mount({ readOnly: true });
    setEndDate("2099-03-20");
    render();
    expect(addListener).not.toHaveBeenCalled();
  });

  it("explains why an unapplied pattern cannot be reviewed", () => {
    const { render, setEndDate } = mount();
    setEndDate("2099-03-20");
    const review = findAll(render(), EventHubPrimaryButton)[0].props;
    expect(review.disabled).toBe(false);
    review.onClick();
    expect(findAll(render(), "p")[0].props.children).toBe('Select "Update dates" or "Reset pattern" before you review.');
  });

  it("does not review until typed pattern edits are applied or reset", () => {
    const { render, apply, calendar, setEndDate } = mount({ template: earlier() });
    setEndDate("2099-03-13");
    apply();
    setEndDate("2099-03-20");
    findAll(render(), EventHubPrimaryButton)[0].props.onClick();

    expect(calendar().schedule.dates).toHaveProperty("2099-03-13", {
      status: RecurrenceDateStatus.SCHEDULED,
      eventId: null,
    });

    findAll(render(), EventHubGhostButton)[1].props.onClick();
    expect(findAll(render(), EventHubGhostButton).map((button) => button.props.children))
      .not.toContain("Reset pattern");
  });

  it("sends the changed dates and keeps the draft and review after a refused save", async () => {
    const onSave = jest.fn().mockRejectedValue(new Error("offline"));
    const { render, apply, calendar } = mount({
      onSave,
      template: {
        ...props.template,
        schedule: {
          ...props.template.schedule,
          version: 4,
          dates: {
            "2099-03-06": { status: SCHEDULED, eventId: null },
            "2099-03-13": { status: CANCELLED, eventId: null },
          },
        },
      },
    });
    const review = () => findAll(render(), SeriesSaveDiff)[0].props;
    const save = async () => {
      findAll(render(), EventHubPrimaryButton)[0].props.onClick();
      review().onConfirm();
      await new Promise(setImmediate);
    };

    calendar().onCancelDate("2099-03-06");
    calendar().onUndoCancelDate("2099-03-13");
    await save();

    expect(onSave).toHaveBeenLastCalledWith(4, expect.objectContaining({
      scheduledDates: undefined,
      cancelDates: ["2099-03-06"],
      restoreDates: ["2099-03-13"],
    }));
    expect(review().after.dates["2099-03-06"].status).toBe(CANCELLED);

    review().onBack();
    apply();
    await save();

    expect(onSave).toHaveBeenLastCalledWith(4, expect.objectContaining({ scheduledDates: ["2099-03-13"] }));
  });

  const savedDate = {
    ...props.template,
    eventData: {
      ...props.template.eventData,
      isActive: true,
      isPrivate: false,
      paused: false,
      paymentsActive: true,
      vacancy: 10,
    },
    schedule: {
      ...props.template.schedule,
      version: 4,
      dates: { "2099-03-06": { status: RecurrenceDateStatus.SCHEDULED, eventId: null } },
    },
  };

  it("creates a saved Scheduled date after one confirmation that states the date and time", async () => {
    let finish = () => {};
    const onCreateSession = jest.fn(() => new Promise<void>((resolve) => { finish = resolve; }));
    const { render, calendar, createDialog } = mount({ onCreateSession, template: savedDate });
    expect(createDialog().open).toBe(false);

    calendar().onCreateSession("2099-03-06");
    expect(createDialog().open).toBe(true);
    expect(createDialog().prompt).toMatchObject({
      when: "Friday 6 March 2099 at 7:00 pm",
      notices: ["People can book it at once."],
    });
    createDialog().onClose();
    expect(createDialog().open).toBe(false);
    expect(onCreateSession).not.toHaveBeenCalled();

    calendar().onCreateSession("2099-03-06");
    createDialog().onConfirm();
    expect(createDialog().open).toBe(false);
    expect(calendar().creatingDate).toBe("2099-03-06");
    // The buttons stay on the page, and a second request does nothing.
    expect(calendar().readOnly).toBe(false);
    calendar().onCreateSession("2099-03-06");
    createDialog().onConfirm();
    expect(findAll(render(), "fieldset").every((fieldset) => fieldset.props.disabled)).toBe(true);
    expect(onCreateSession).toHaveBeenCalledTimes(1);
    expect(onCreateSession).toHaveBeenCalledWith(4, "2099-03-06");

    finish();
    await new Promise(setImmediate);
    expect(calendar().creatingDate).toBeUndefined();
  });

  it("says that a private session is private, and shows a failure", async () => {
    const { render, calendar, createDialog } = mount({
      onCreateSession: jest.fn().mockRejectedValue(new Error("offline")),
      template: { ...savedDate, eventData: { ...savedDate.eventData, isPrivate: true } },
    });

    calendar().onCreateSession("2099-03-06");
    expect(createDialog().prompt?.notices).toEqual(["It is private. People with the link can book it at once."]);
    createDialog().onConfirm();
    await new Promise(setImmediate);

    expect(findAll(render(), "p")[0].props.children)
      .toBe("Could not confirm the new session. Refresh the page to check.");
  });

  it.each([
    ["a validation error", new ValidationError("The session on 2099-03-06 has ended")],
    ["a refused user", new AuthorizationError("You are not allowed to update this recurrence series")],
  ])("shows the message of %s", async (_case, failure) => {
    const { render, calendar, createDialog } = mount({
      onCreateSession: jest.fn().mockRejectedValue(failure),
      template: savedDate,
    });

    calendar().onCreateSession("2099-03-06");
    createDialog().onConfirm();
    await new Promise(setImmediate);

    expect(findAll(render(), "p")[0].props.children).toBe(failure.message);
  });

  it.each([
    ["a lost response", new TypeError("Failed to fetch"), 'Could not confirm the save. Select "Save schedule" again. It cannot save twice.'],
    ["a refusal for people", new ValidationError("Add a ticket type before reserving places"),
      "Add a ticket type before reserving places"],
    ["a refusal for developers", new ValidationError("startTime must use HH:mm"), "Could not save the schedule. Try again."],
  ])("says what is known after %s", async (_case, failure, message) => {
    const { render, calendar } = mount({ onSave: jest.fn().mockRejectedValue(failure), template: savedDate });

    calendar().onCancelDate("2099-03-06");
    findAll(render(), EventHubPrimaryButton)[0].props.onClick();
    findAll(render(), SeriesSaveDiff)[0].props.onConfirm();
    await new Promise(setImmediate);

    expect(findAll(render(), "p").map((p) => p.props.children)).toContain(message);
  });

  it("closes the dialog without a new session when the series changes behind it", () => {
    const onCreateSession = jest.fn();
    const overrides = { onCreateSession, template: savedDate };
    const { calendar, createDialog } = mount(overrides);

    calendar().onCreateSession("2099-03-06");
    // The page got a newer version of the series, for example after the nightly job.
    overrides.template = { ...savedDate, schedule: { ...savedDate.schedule, version: 5 } };
    expect(createDialog().open).toBe(false);
    createDialog().onConfirm();
    expect(onCreateSession).not.toHaveBeenCalled();
  });

  it("ignores the second click of a double click that opened the dialog", () => {
    const onClose = jest.fn();
    const onConfirm = jest.fn();
    const click = (openedAt: number) => {
      const prompt = { date: "2099-03-06", version: 4, when: "", notices: [], openedAt };
      const dialog = CreateSessionDialog({ open: true, prompt, onClose, onConfirm });
      dialog.props.onClose();
      findAll(dialog, EventHubPrimaryButton)[0].props.onClick();
    };

    click(Date.now());
    expect([onClose, onConfirm].map((action) => action.mock.calls.length)).toEqual([0, 0]);
    click(Date.now() - 1000);
    expect([onClose, onConfirm].map((action) => action.mock.calls.length)).toEqual([1, 1]);
  });

  it("says that another session starts at that time before it creates one", () => {
    const { calendar, createDialog } = mount({
      template: {
        ...savedDate,
        schedule: {
          ...savedDate.schedule,
          dates: { ...savedDate.schedule.dates, "2099-03-13": { status: CREATED, eventId: "moved" as never } },
        },
      },
      // Friday 6 March 2099 at 19:00 in Sydney.
      sessionStarts: new Map([["moved" as never, new Date("2099-03-06T08:00:00Z")]]),
    });

    calendar().onCreateSession("2099-03-06");

    expect(createDialog().prompt?.notices).toContain("Another session of this series already starts at that time.");
  });

  const reserved = [{ name: "A", email: "a@example.com", slots: 1 }];
  it.each([
    ["registration is closed", { registrationDeadline: Timestamp.fromMillis(-1e13) }, [], "Registration for it has closed."],
    ["bookings are paused", { paused: true }, [], "Bookings are paused."],
    ["payments are off", { paymentsActive: false }, [], "People cannot book it yet."],
    ["a private session has payments off", { paymentsActive: false, isPrivate: true }, [],
      "It is private. People cannot book it yet."],
    ["places are reserved", {}, reserved, ""],
    ["no place is free", { vacancy: 0 }, [], ""],
  ])("makes the correct booking claim when %s", (_case, eventData, reservedSlots, notice) => {
    const { calendar, createDialog } = mount({
      template: {
        ...savedDate,
        eventData: { ...savedDate.eventData, ...eventData },
        schedule: { ...savedDate.schedule, reservedSlots },
      },
    });

    calendar().onCreateSession("2099-03-06");

    expect(createDialog().prompt?.notices).toEqual(notice ? [notice] : []);
  });

  it("says that a session has started", () => {
    // 19:30 on 6 March 2099 in Sydney, during the session.
    jest.useFakeTimers({ now: new Date("2099-03-06T08:30:00Z") });
    const { calendar, createDialog } = mount({
      template: {
        ...savedDate,
        eventData: {
          ...savedDate.eventData,
          startDate: Timestamp.fromMillis(0),
          endDate: Timestamp.fromMillis(3_600_000),
          registrationDeadline: Timestamp.fromMillis(0),
        },
      },
    });

    calendar().onCreateSession("2099-03-06");
    jest.useRealTimers();

    expect(createDialog().prompt?.notices).toEqual(["It has already started.", "Registration for it has closed."]);
  });

  it("passes the new session to the calendar only while the page accepts changes", () => {
    const focusDate = (readOnly: boolean) =>
      (mount({ readOnly, focusDate: "2099-03-06" }).calendar() as never as { focusDate?: string }).focusDate;

    expect(focusDate(false)).toBe("2099-03-06");
    expect(focusDate(true)).toBeUndefined();
  });

  it("shows the month that the page keeps, and tells the page when it changes", () => {
    const onMonthChange = jest.fn();
    const { apply, calendar } = mount({ month: "2099-05", onMonthChange });

    expect(calendar().month).toBe("2099-05");
    apply();
    expect(onMonthChange).toHaveBeenCalledWith("2099-03");
  });

  it("opens on the month of the next date", () => {
    expect(mount({ template: savedDate }).calendar().month).toBe("2099-03");
  });

  it("does not create while there are unsaved changes, and offers no create for an inactive series", () => {
    const { calendar, createDialog, setEndDate } = mount({ template: savedDate });
    expect(calendar().createBlockedReason).toBeUndefined();

    setEndDate("2099-03-20");
    expect(calendar().createBlockedReason).toBe("Save or discard your changes before you create a session now.");
    calendar().onCreateSession("2099-03-06");
    expect(createDialog().open).toBe(false);

    const inactive = mount({ template: { ...savedDate, eventData: { ...savedDate.eventData, isActive: false } } });
    expect(inactive.calendar().onCreateSession).toBeUndefined();
  });
});
