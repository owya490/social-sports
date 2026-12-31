import { ReactElement } from "react";
import { DashboardLaunchBanner } from "./DashboardLaunchBanner";
import { RECURRING_EVENTS_BANNER_ENDS, RecurringEventsBanner } from "./RecurringEventsBanner";

// Reads the store as a browser does after the first render.
jest.mock("react", () => ({
  ...jest.requireActual("react"),
  useSyncExternalStore: (_subscribe: unknown, getSnapshot: () => unknown) => getSnapshot(),
}));

type Banner = ReactElement<{ children: ReactElement<{ children: ReactElement<{ onClick: () => void }>[] }> }> | null;

describe("RecurringEventsBanner", () => {
  let stored: Record<string, string>;
  const show = () => RecurringEventsBanner() as Banner;
  const controls = () => show()!.props.children.props.children;

  beforeEach(() => {
    stored = {};
    jest.useFakeTimers({ now: RECURRING_EVENTS_BANNER_ENDS - 1 });
    Object.assign(global, {
      window: { dispatchEvent: jest.fn() },
      localStorage: {
        getItem: (key: string) => stored[key] ?? null,
        setItem: (key: string, value: string) => { stored[key] = value; },
      },
    });
  });
  afterEach(() => jest.useRealTimers());

  it.each([
    ["the link", 0],
    ["the dismiss button", 1],
  ])("stays until the organiser selects %s, and leaves the other banner", (_control, index) => {
    expect(show()).not.toBeNull();
    expect(show()).not.toBeNull();
    controls()[index].props.onClick();
    expect(show()).toBeNull();
    expect(DashboardLaunchBanner()).not.toBeNull();
  });

  it("stops at the end date", () => {
    jest.setSystemTime(RECURRING_EVENTS_BANNER_ENDS);
    expect(show()).toBeNull();
  });

  it("can be dismissed when storage fails", () => {
    const blocked = () => {
      throw new Error("Storage is blocked");
    };
    Object.assign(global, { localStorage: { getItem: blocked, setItem: blocked } });
    controls()[1].props.onClick();
    expect(show()).toBeNull();
  });
});
