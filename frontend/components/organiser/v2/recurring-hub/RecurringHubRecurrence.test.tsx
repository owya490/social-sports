import { Children, ComponentProps, EffectCallback, isValidElement, ReactElement, ReactNode } from "react";
import { EventHubGhostButton, EventHubPrimaryButton } from "@/components/organiser/v2/event-hub/EventHubStage";
import { EMPTY_RECURRENCE_TEMPLATE, Frequency, RecurrenceDateStatus } from "@/interfaces/RecurringEventTypes";
import { RecurringHubRecurrence } from "./RecurringHubRecurrence";
import { SeriesSaveDiff } from "./SeriesSaveDiff";
import { SeriesScheduleCalendar } from "./SeriesScheduleCalendar";

type AnyElement = ReactElement<{
  children?: ReactNode;
  type?: string;
  checked?: boolean;
  tabIndex?: number;
  onBack: () => void;
  onConfirm: () => void;
  onUndoCancelDate: (date: string) => void;
  after: { dates: Record<string, { status: string }> };
  disabled?: boolean;
  schedule: { dates: Record<string, unknown> };
  onClick: () => void;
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
    onUnsavedChange: jest.fn(),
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
      calendar: () => findAll(render(), SeriesScheduleCalendar)[0].props,
      setEndDate: (value: string) =>
        findAll(render(), "input").filter((input) => input.props.type === "date")[1].props.onChange({ target: { value } }),
    };
  }

  const addListener = jest.fn();
  const removeListener = jest.fn();
  beforeEach(() => {
    addListener.mockClear();
    removeListener.mockClear();
    Object.assign(global, { window: { addEventListener: addListener, removeEventListener: removeListener } });
  });
  afterEach(() => {
    jest.restoreAllMocks();
    Reflect.deleteProperty(global, "window");
  });

  it("discards every unsaved edit, including removed dates", () => {
    const { render, apply, calendar, setEndDate } = mount();
    const discard = () => findAll(render(), EventHubGhostButton)
      .find((button) => button.props.children === "Discard changes");
    expect(discard()).toBeUndefined();

    setEndDate("2099-03-20");
    const button = discard()!;
    expect(props.onUnsavedChange).toHaveBeenLastCalledWith(true);
    button.props.onClick();
    expect(discard()).toBeUndefined();
    expect(props.onUnsavedChange).toHaveBeenLastCalledWith(false);

    apply();
    calendar().onCancelDate("2099-03-13");
    findAll(render(), "input").find((input) => input.props.type === "checkbox")!
      .props.onChange({ target: { checked: true } });
    discard()!.props.onClick();
    expect(calendar().schedule.dates).toEqual({});
    expect(findAll(render(), "input").find((input) => input.props.type === "checkbox")!.props.checked).toBe(false);

    apply();
    expect(Object.keys(calendar().schedule.dates)).toEqual(["2099-03-06", "2099-03-13"]);
  });

  it("leaves out a removed new date when the pattern is applied again", () => {
    const { apply, calendar, setEndDate } = mount();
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
    expect(findAll(render(), "p")[0].props.children).toBe("Apply the pattern or reset it before you review.");
  });

  it("does not review until typed pattern edits are applied or reset", () => {
    const { render, apply, calendar, setEndDate } = mount();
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
    const { SCHEDULED, CANCELLED } = RecurrenceDateStatus;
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
});
