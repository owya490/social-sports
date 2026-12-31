import { Children, EffectCallback, isValidElement, ReactElement, ReactNode } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { EMPTY_RECURRENCE_TEMPLATE } from "@/interfaces/RecurringEventTypes";
import { RecurringHubRecurrence } from "./RecurringHubRecurrence";
import { RECURRING_WALKTHROUGH_STEPS, RecurringWalkthrough } from "./RecurringWalkthrough";

jest.mock("@/components/events/create/forms/ReservedSlotsForm", () => ({ ReservedSlotsForm: () => null }));
jest.mock("@headlessui/react", () => ({ Dialog: () => null, DialogPanel: () => null, DialogTitle: () => null, Transition: () => null, TransitionChild: () => null }));
jest.mock("next/navigation", () => ({ useRouter: () => ({}) }));

type Element = ReactElement<{ children?: ReactNode; onClick: () => void }>;

function find(node: ReactNode, text: string): Element | undefined {
  for (const child of Children.toArray(node)) {
    if (!isValidElement(child)) continue;
    const element = child as Element;
    const found = element.props.children === text ? element : find(element.props.children, text);
    if (found) return found;
  }
}

function mount(storage: Pick<Storage, "getItem" | "setItem">) {
  const setState = jest.fn();
  const initial: unknown[] = [];
  const react = jest.requireActual<typeof import("react")>("react");
  const useState = jest.spyOn(react, "useState").mockImplementation((value?: unknown) => {
    initial.push(typeof value === "function" ? value() : value);
    return [initial[initial.length - 1], setState];
  });
  const effects: EffectCallback[] = [];
  const useEffect = jest.spyOn(react, "useEffect").mockImplementation((effect) => void effects.push(effect));
  Object.assign(global, { window: { localStorage: storage } });
  const view = RecurringWalkthrough();
  useState.mockRestore();
  useEffect.mockRestore();
  return { view, setState, open: initial[0], effect: effects[0] };
}

const blocked = () => {
  throw new Error("Storage is blocked");
};

it.each([
  ["the first time", () => null, true],
  ["after it was seen", () => "1", false],
  ["when storage fails", blocked, false],
])("opens by itself only %s", (_, getItem, opens) => {
  expect(mount({ getItem, setItem: jest.fn() }).open).toBe(opens);
});

it.each([jest.fn(), jest.fn(blocked)])("closes on Skip and remembers it", (setItem) => {
  const { view, setState } = mount({ getItem: () => "1", setItem });

  find(view, "Skip")!.props.onClick();

  expect(setItem).toHaveBeenCalledWith("organiser-recurring-walkthrough-seen", "1");
  expect(setState).toHaveBeenLastCalledWith(false);
});

it("moves to the next step", () => {
  const { view, setState } = mount({ getItem: () => null, setItem: jest.fn() });

  find(view, "Next")!.props.onClick();

  expect(setState).toHaveBeenLastCalledWith(1);
});

function runEffect(element: object | null) {
  const { effect } = mount({ getItem: () => null, setItem: jest.fn() });
  const body = { style: { paddingBottom: "" } };
  const querySelector = jest.fn(() => element);
  Object.assign(global, {
    document: { body, querySelector },
    window: { matchMedia: () => ({ matches: true }) },
  });
  return { clear: effect(), body, querySelector };
}

it("rings the target of the open step and removes the ring", () => {
  const element = { classList: { add: jest.fn(), remove: jest.fn() }, scrollIntoView: jest.fn() };
  const { clear, body, querySelector } = runEffect(element);

  expect(querySelector).toHaveBeenCalledWith('[data-tour="series-calendar"]');
  expect(element.classList.add).toHaveBeenCalled();
  expect(element.scrollIntoView).toHaveBeenCalledWith({ block: "start", behavior: "instant" });
  expect(body.style.paddingBottom).toBe("60vh");
  (clear as () => void)();
  expect(element.classList.remove.mock.calls).toEqual(element.classList.add.mock.calls);
  expect(body.style.paddingBottom).toBe("");
});

it("shows a step without a ring when its target is missing", () => {
  const { clear, body } = runEffect(null);

  expect(clear).toBeUndefined();
  expect(body.style.paddingBottom).toBe("");
});

it("has a target on the Recurrence tab for each step", () => {
  const html = renderToStaticMarkup(
    <RecurringHubRecurrence
      template={{
        ...EMPTY_RECURRENCE_TEMPLATE,
        schedule: {
          dates: {},
          startTime: "19:00",
          timeZone: "Australia/Sydney",
          createDaysBefore: 1,
          reservedSlots: [],
          version: 1,
        },
      }}
      sessions={[]}
      sessionStarts={new Map()}
      capacity={10}
      readOnly={false}
      onSave={jest.fn()}
      onCreateSession={jest.fn()}
      onMonthChange={jest.fn()}
      onUnsavedChange={jest.fn()}
      onDateFocused={jest.fn()}
    />
  );

  for (const { target } of RECURRING_WALKTHROUGH_STEPS) expect(html).toContain(`data-tour="${target}"`);
});
