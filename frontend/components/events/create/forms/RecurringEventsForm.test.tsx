import { DEFAULT_RECURRENCE_FORM_DATA, Frequency, NewRecurrenceFormData } from "@/interfaces/RecurringEventTypes";
import { Timestamp } from "firebase/firestore";
import { Children, ComponentProps, isValidElement, ReactElement, ReactNode } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { createdNote, newDateRefusal, RecurringEventsForm } from "./RecurringEventsForm";
import { RecurringEventsPreviewTable } from "./RecurringEventsPreviewTable";

jest.mock("./form.css", () => ({}));
jest.mock("@/components/organiser/v2/event-hub/EventHubStage", () => ({ EventHubGhostButton: () => null }));
jest.mock("@mantine/core", () => ({ Radio: () => null, Switch: () => null }));
jest.mock("@material-tailwind/react", () => ({ Option: () => null, Select: () => null }));
jest.mock("./RecurringEventsPreviewTable", () => ({ RecurringEventsPreviewTable: jest.fn(() => null) }));

describe("RecurringEventsForm", () => {
  it.each(Object.values(Frequency))("offers up to 28 days before for a %s series", (frequency) => {
    const markup = renderToStaticMarkup(
      <RecurringEventsForm
        startDate="2027-03-01"
        newRecurrenceData={{ ...DEFAULT_RECURRENCE_FORM_DATA, frequency }}
        setRecurrenceData={() => {}}
        hideEnableSwitch
      />
    );
    expect(markup).toContain(">28 days</option>");
    expect(markup).not.toContain(">29 days</option>");
  });

  function previewDates(startDate: string, dates?: string[]) {
    jest.mocked(RecurringEventsPreviewTable).mockClear();
    renderToStaticMarkup(
      <RecurringEventsForm
        startDate={startDate}
        newRecurrenceData={{
          ...DEFAULT_RECURRENCE_FORM_DATA,
          recurrenceEnabled: true,
          recurrenceAmount: 2,
          dates,
        }}
        setRecurrenceData={() => {}}
        hideEnableSwitch
      />
    );
    const [[{ recurrenceDates, createdNote }]] = jest.mocked(RecurringEventsPreviewTable).mock.calls;
    recurrenceDates.forEach((date) => expect(createdNote(date)).toMatch(/^(Will be created|Created)/));
    return recurrenceDates.map((date) => date.toDate().getDate());
  }

  it("lists every session date, with the first", () => {
    expect(previewDates("2027-03-01")).toEqual([1, 8, 15]);
  });

  it("accepts a mistyped year that starts with zero", () => {
    expect(previewDates("0202-03-01")).toEqual([1, 8, 15]);
  });

  it("lists the chosen dates in place of the pattern dates", () => {
    expect(previewDates("2027-03-01", ["2027-03-01", "2027-03-03", "2027-03-15"])).toEqual([1, 3, 15]);
  });

  const series = {
    dates: ["2027-03-01", "2027-03-15"],
    patternDates: ["2027-03-01", "2027-03-08", "2027-03-15"],
    startDate: "2027-03-01",
    today: "2027-02-20",
  };

  it.each([
    ["", "Choose a valid date."],
    ["2027-03-15", "That date is already in the series."],
    ["2027-02-19", "That date is in the past."],
    ["2027-02-25", "Choose a date after the first session, Monday 1 March 2027."],
    ["2029-02-21", "Choose a date no later than Tuesday 20 February 2029."],
    ["2029-02-20", undefined],
    ["2027-03-08", undefined],
  ])("checks the added date %p", (date, refusal) => {
    expect(newDateRefusal(date, series)).toBe(refusal);
  });

  it("says when each session is created, by the rule of the nightly job", () => {
    const now = new Date("2027-02-20T12:00:00Z");
    const localDay = new Date("2027-02-20T13:00:00Z").getDate();
    expect(createdNote("2027-03-02", 9, now)).toMatch(new RegExp(`^Will be created (Sat|Sun) ${localDay} Feb$`));
    expect(createdNote("2027-03-02", 10, now)).toBe("Created immediately");
    expect(createdNote("2027-03-02", 28, now)).toBe("Created immediately");
  });

  it("refuses a date when the series has 99 dates", () => {
    const dates = Array.from({ length: 99 }, (_, index) => `old-${index}`);
    expect(newDateRefusal("2027-03-03", { ...series, dates })).toBe(
      "A series cannot have more than 99 scheduled dates."
    );
  });

  it.each(["", "20277-03-01", "9999-12-31"])("shows no dates for the start date %p", (startDate) => {
    expect(previewDates(startDate)).toEqual([]);
  });
});

type AnyElement = ReactElement<{
  children?: ReactNode;
  value?: string;
  onChange: (event: { target: { value: string } }) => void;
  onSubmit: (event: { preventDefault: () => void }) => void;
  onClick: () => void;
  onRemove: (date: Timestamp) => void;
}>;

function findAll(node: ReactNode, type: unknown): AnyElement[] {
  return Children.toArray(node).flatMap((child) => {
    if (!isValidElement(child)) return [];
    const element = child as AnyElement;
    return [...(element.type === type ? [element] : []), ...findAll(element.props.children, type)];
  });
}

describe("RecurringEventsForm date changes", () => {
  const untouched: NewRecurrenceFormData = {
    ...DEFAULT_RECURRENCE_FORM_DATA,
    recurrenceEnabled: true,
    recurrenceAmount: 2,
  };
  const pattern = ["2027-03-01", "2027-03-08", "2027-03-15"];

  // Calls the component as a function, with state that lasts between calls.
  function mount() {
    const state: unknown[] = [];
    let index = 0;
    jest.spyOn(jest.requireActual<typeof import("react")>("react"), "useState")
      .mockImplementation((initial?: unknown) => {
        const slot = index++;
        if (!(slot in state)) state[slot] = initial;
        return [state[slot], (next: unknown) => {
          state[slot] = typeof next === "function" ? next(state[slot]) : next;
        }];
      });
    let data = untouched;
    const onPendingDateChange = jest.fn();
    const props: ComponentProps<typeof RecurringEventsForm> = {
      startDate: pattern[0],
      newRecurrenceData: data,
      setRecurrenceData: (next) => {
        data = next;
      },
      hideEnableSwitch: true,
      onPendingDateChange,
    };
    const render = () => {
      index = 0;
      return RecurringEventsForm({ ...props, newRecurrenceData: data });
    };
    const dateField = () => findAll(render(), "input")[0];
    const type = (value: string) => dateField().props.onChange({ target: { value } });
    return {
      onPendingDateChange,
      data: () => data,
      field: () => dateField().props.value,
      text: () => renderToStaticMarkup(render()),
      type,
      add: (value: string) => {
        type(value);
        findAll(render(), "form")[0].props.onSubmit({ preventDefault: () => {} });
      },
      remove: (day: string) =>
        findAll(render(), RecurringEventsPreviewTable)[0].props
          .onRemove(Timestamp.fromDate(new Date(`${day}T00:00`))),
      frequency: (label: string) =>
        findAll(render(), "button").find((button) => button.props.children === label)!.props.onClick(),
      amount: (value: string) =>
        findAll(render(), "select")[0].props.onChange({ target: { value } }),
    };
  }

  beforeEach(() => jest.useFakeTimers({ now: new Date("2027-02-20T12:00") }));
  afterEach(() => {
    jest.useRealTimers();
    jest.restoreAllMocks();
  });

  it("keeps a list of dates only while it differs from the pattern", () => {
    const form = mount();
    form.remove("2027-03-08");
    expect(form.data().dates).toEqual(["2027-03-01", "2027-03-15"]);
    form.add("2027-03-03");
    expect(form.data().dates).toEqual(["2027-03-01", "2027-03-03", "2027-03-15"]);
    expect(form.text()).toContain("With your changes, this series has 3 sessions.");
    form.remove("2027-03-03");
    form.add("2027-03-08");
    expect(form.data()).toEqual(untouched);
    expect(form.data()).not.toHaveProperty("dates");
  });

  it("reports the date in the field until it is added", () => {
    const form = mount();
    form.type("2027-02-01");
    expect(form.onPendingDateChange).toHaveBeenLastCalledWith("2027-02-01");
    form.add("2027-02-01");
    expect(form.field()).toBe("2027-02-01");
    form.add("2027-03-03");
    expect(form.onPendingDateChange).toHaveBeenLastCalledWith("");
    expect(form.field()).toBe("");
  });

  it.each([
    ["frequency", (form: ReturnType<typeof mount>) => form.frequency("Monthly")],
    ["number of sessions", (form: ReturnType<typeof mount>) => form.amount("3")],
  ])("removes the date changes when the %s changes, and says so", (_, change) => {
    const form = mount();
    form.remove("2027-03-08");
    change(form);
    expect(form.data()).not.toHaveProperty("dates");
    expect(form.text()).toContain("Your date changes were removed.");
  });

  it("keeps the date changes when the same frequency is selected again", () => {
    const form = mount();
    form.remove("2027-03-08");
    form.frequency("Weekly");
    expect(form.data().dates).toEqual(["2027-03-01", "2027-03-15"]);
  });
});
