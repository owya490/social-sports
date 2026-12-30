import { DEFAULT_RECURRENCE_FORM_DATA, Frequency } from "@/interfaces/RecurringEventTypes";
import { renderToStaticMarkup } from "react-dom/server";
import { RecurringEventsForm } from "./RecurringEventsForm";
import { RecurringEventsPreviewTable } from "./RecurringEventsPreviewTable";

jest.mock("./form.css", () => ({}));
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

  function previewDates(startDate: string) {
    jest.mocked(RecurringEventsPreviewTable).mockClear();
    renderToStaticMarkup(
      <RecurringEventsForm
        startDate={startDate}
        newRecurrenceData={{ ...DEFAULT_RECURRENCE_FORM_DATA, recurrenceEnabled: true, recurrenceAmount: 2 }}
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

  it.each(["", "20277-03-01", "9999-12-31"])("shows no dates for the start date %p", (startDate) => {
    expect(previewDates(startDate)).toEqual([]);
  });
});
