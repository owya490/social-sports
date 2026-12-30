import { Children, isValidElement, ReactElement, ReactNode } from "react";
import { highlight, RecurringWalkthrough } from "./RecurringWalkthrough";

jest.mock("@headlessui/react", () => ({ Dialog: () => null, DialogPanel: () => null, DialogTitle: () => null }));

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
  const useEffect = jest.spyOn(react, "useEffect").mockImplementation(() => undefined);
  Object.assign(global, { window: { localStorage: storage } });
  const view = RecurringWalkthrough();
  useState.mockRestore();
  useEffect.mockRestore();
  return { view, setState, open: initial[0] };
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

function page(element: object | null) {
  const body = { style: { paddingBottom: "" } };
  Object.assign(global, {
    document: { body, querySelector: () => element },
    window: { matchMedia: () => ({ matches: true }) },
  });
  return body;
}

it("rings the target of a step and removes the ring", () => {
  const element = { classList: { add: jest.fn(), remove: jest.fn() }, scrollIntoView: jest.fn() };
  const body = page(element);

  const clear = highlight([["[data-walkthrough]"]])!;

  expect(element.classList.add).toHaveBeenCalled();
  expect(element.scrollIntoView).toHaveBeenCalledWith({ block: "start", behavior: "instant" });
  clear();
  expect(element.classList.remove.mock.calls).toEqual(element.classList.add.mock.calls);
  expect(body.style.paddingBottom).toBe("");
});

it("shows a step without a ring when its target is missing", () => {
  const body = page(null);

  expect(highlight([["[data-walkthrough]"]])).toBeUndefined();
  expect(body.style.paddingBottom).toBe("");
});
