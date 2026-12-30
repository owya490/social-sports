import { DEFAULT_RECURRENCE_FORM_DATA } from "@/interfaces/RecurringEventTypes";
import { renderToStaticMarkup } from "react-dom/server";
import { RecurringEventsForm } from "./RecurringEventsForm";
import { RecurringEventsPreviewTable } from "./RecurringEventsPreviewTable";

jest.mock("./form.css", () => ({}));
jest.mock("@mantine/core", () => ({ Radio: () => null, Switch: () => null }));
jest.mock("@material-tailwind/react", () => ({ Option: () => null, Select: () => null }));
jest.mock("./RecurringEventsPreviewTable", () => ({ RecurringEventsPreviewTable: jest.fn(() => null) }));

describe("RecurringEventsForm", () => {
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
