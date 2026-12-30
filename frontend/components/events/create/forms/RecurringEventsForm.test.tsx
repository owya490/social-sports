import { DEFAULT_RECURRENCE_FORM_DATA, Frequency, SeriesDateChanges } from "@/interfaces/RecurringEventTypes";
import { renderToStaticMarkup } from "react-dom/server";
import { newDateRefusal, RecurringEventsForm } from "./RecurringEventsForm";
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

  function previewDates(startDate: string, dateChanges?: SeriesDateChanges) {
    jest.mocked(RecurringEventsPreviewTable).mockClear();
    renderToStaticMarkup(
      <RecurringEventsForm
        startDate={startDate}
        newRecurrenceData={{
          ...DEFAULT_RECURRENCE_FORM_DATA,
          recurrenceEnabled: true,
          recurrenceAmount: 2,
          dateChanges,
        }}
        setRecurrenceData={() => {}}
        hideEnableSwitch
      />
    );
    const [[{ recurrenceDates }]] = jest.mocked(RecurringEventsPreviewTable).mock.calls;
    return recurrenceDates.map((date) => date.toDate().getDate());
  }

  it("lists every session date, with the first", () => {
    expect(previewDates("2027-03-01")).toEqual([1, 8, 15]);
  });

  it("lists the added dates and not the removed dates", () => {
    expect(previewDates("2027-03-01", { added: ["2027-03-03"], removed: ["2027-03-08"] })).toEqual([1, 3, 15]);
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
