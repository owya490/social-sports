import { Children, isValidElement, ReactElement, ReactNode } from "react";
import { RecurringWalkthrough } from "./RecurringWalkthrough";

jest.mock("@/components/organiser/v2/shared/OrganiserModalDialog", () => ({ OrganiserModalDialog: () => null }));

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
  const react = jest.requireActual<typeof import("react")>("react");
  const useState = jest.spyOn(react, "useState").mockImplementation((initial?: unknown) => [initial, setState]);
  const useEffect = jest.spyOn(react, "useEffect").mockImplementation((effect) => void effect());
  Object.assign(global, { window: { localStorage: storage } });
  const view = RecurringWalkthrough();
  useState.mockRestore();
  useEffect.mockRestore();
  return { view, setState };
}

const blocked = () => {
  throw new Error("Storage is blocked");
};

it.each([
  ["the first time", () => null, true],
  ["after it was seen", () => "1", false],
  ["when storage fails", blocked, false],
])("opens by itself only %s", (_, getItem, opens) => {
  const { setState } = mount({ getItem, setItem: jest.fn() });

  expect(setState.mock.calls).toEqual(opens ? [[true]] : []);
});

it.each([jest.fn(), jest.fn(blocked)])("closes on Skip and remembers it", (setItem) => {
  const { view, setState } = mount({ getItem: () => "1", setItem });

  find(view, "Skip")!.props.onClick();

  expect(setItem).toHaveBeenCalledWith("organiser-recurring-walkthrough-seen", "1");
  expect(setState).toHaveBeenLastCalledWith(false);
});
