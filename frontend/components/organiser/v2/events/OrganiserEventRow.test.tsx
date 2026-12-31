import { DEFAULT_SEARCH, SortByCategory } from "@/components/Filter/OrganiserFilterDialog";
import { RecurringHubHeader } from "@/components/organiser/v2/recurring-hub/RecurringHubHeader";
import { RecurringTemplateRow } from "@/components/organiser/v2/recurring/RecurringTemplateRow";
import { filterAndSortRecurringTemplates } from "@/components/organiser/v2/recurring/useOrganiserRecurringFilters";
import { EMPTY_EVENT_TICKET_TYPE, EventTicketTypeId } from "@/interfaces/EventTicketTypeTypes";
import { EmptyEventData, EventData, EventId } from "@/interfaces/EventTypes";
import { EMPTY_RECURRENCE_TEMPLATE, Frequency, RecurrenceDateStatus } from "@/interfaces/RecurringEventTypes";
import { ReactNode } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { getEventHoverFlags } from "./EventHoverBody";
import { OrganiserEventRow } from "./OrganiserEventRow";

jest.mock("react-day-picker/dist/style.css", () => ({}));

jest.mock("next/navigation", () => ({
  usePathname: () => "/organiser/v2/event/dashboard",
  useRouter: () => ({ push: jest.fn() }),
}));

jest.mock("@/components/organiser/OrganiserBreadcrumbs", () => ({ OrganiserBreadcrumbs: () => null }));

jest.mock("@/components/organiser/v2/shared/EntityHoverPreview", () => ({
  ...jest.requireActual("@/components/organiser/v2/shared/EntityHoverPreview"),
  EntityHoverPreview: ({ children }: { children: ReactNode }) => <>{children}</>,
}));

jest.mock("@/services/src/users/usersService", () => ({
  getPrivateUserById: jest.fn(),
}));

jest.mock("@/services/src/functions/functionsUtils", () => ({
  executeGlobalAppControllerFunction: jest.fn(),
}));

jest.mock("@/services/src/recurringEvents/recurringEventsUtils", () => ({
  findRecurrenceTemplateDoc: jest.fn(),
}));

const event: EventData = {
  ...EmptyEventData,
  eventId: "event-status-test" as EventId,
  name: "Friday social volleyball",
  price: 1500,
  capacity: 24,
  vacancy: 6,
  paymentsActive: true,
  eventTicketTypes: {},
};

describe("Organiser event row status", () => {
  it("shows all applicable operational states in the linked row", () => {
    const markup = renderToStaticMarkup(
      <OrganiserEventRow event={{ ...event, paused: true, isPrivate: true, paymentsActive: false }} />
    );

    expect(markup).toContain("Bookings paused");
    expect(markup).toContain("Private");
    expect(markup).toContain("Payments off");
    expect(markup).toContain('href="/organiser/v2/event/event-status-test"');
    expect(markup).toContain("18/24");
  });

  it("leaves ordinary rows without an empty status line", () => {
    const markup = renderToStaticMarkup(<OrganiserEventRow event={event} />);

    expect(markup).not.toContain("<ul");
  });

  it.each([
    [0, 1500, "Bookings off"],
    [1500, 0, "Payments off"],
  ])("uses ticket-type price %i instead of legacy price %i for the off label", (price, legacyPrice, label) => {
    const markup = renderToStaticMarkup(
      <OrganiserEventRow event={{
        ...event,
        price: legacyPrice,
        paymentsActive: false,
        eventTicketTypes: { ["general" as EventTicketTypeId]: { ...EMPTY_EVENT_TICKET_TYPE, price } },
      }} />
    );

    expect(markup).toContain(label);
    expect(markup).not.toContain(label === "Bookings off" ? "Payments off" : "Bookings off");
  });

  it("keeps secondary hover information without repeating row-visible states", () => {
    const flagged = { ...event, paused: true, isPrivate: true, paymentsActive: false, waitlistEnabled: false };
    const formId = "form-status-test" as EventData["formId"];

    expect(getEventHoverFlags(flagged)).toBe("");
    expect(getEventHoverFlags({
      ...flagged, waitlistEnabled: true, bookingApprovalEnabled: true, promotionalCodesEnabled: true, formId,
    })).toBe("Waitlist · Approval required · Promo codes · Form attached");
  });

  it.each([
    ["Active", true, "2099-03-06"],
    ["Paused", false, "2099-03-06"],
    ["Ended", true, "2000-03-06"],
    ["Updating", true, undefined],
  ])("shows recurring privacy while retaining the %s generation state", (label, recurrenceEnabled, date) => {
    const template = {
      ...EMPTY_RECURRENCE_TEMPLATE,
      eventData: { ...event, isActive: true, isPrivate: true },
      recurrenceData: {
        ...EMPTY_RECURRENCE_TEMPLATE.recurrenceData,
        recurrenceEnabled,
      },
      schedule: date ? {
        timeZone: "Australia/Sydney",
        startTime: "19:00",
        createDaysBefore: 1,
        reservedSlots: [],
        version: 1,
        lastPattern: { frequency: Frequency.WEEKLY, startDate: date, endDate: date },
        dates: { [date]: { status: RecurrenceDateStatus.SCHEDULED } },
      } : undefined,
    };
    const markup = renderToStaticMarkup(<RecurringTemplateRow template={template} />);

    expect(markup).toContain("Private");
    expect(markup).toContain(date ? `${label} · Weekly` : ">Updating</span>");
    expect(markup.includes("creates sessions 1 day before")).toBe(label === "Active");
    if (label === "Updating") expect(markup).not.toContain("Next:");
    expect(markup).not.toContain("Bookings paused");
  });

  it("disables series deletion until a date map has loaded", () => {
    const template = { ...EMPTY_RECURRENCE_TEMPLATE, eventData: event };
    const converted = {
      ...template,
      schedule: {
        timeZone: "Australia/Sydney",
        startTime: "19:00",
        createDaysBefore: 1,
        reservedSlots: [],
        version: 1,
        dates: {},
      },
    };
    const props = { loading: false, recurrenceTemplateId: template.recurrenceTemplateId };
    const actionButton = /<button[^>]*aria-label="Series actions"[^>]*>/;
    const unconverted = renderToStaticMarkup(<RecurringHubHeader {...props} template={template} />);
    expect(unconverted.match(actionButton)?.[0]).toContain(' disabled=""');

    const convertedMarkup = renderToStaticMarkup(<RecurringHubHeader {...props} template={converted} />);
    const remote = {
      ...converted,
      schedule: {
        ...converted.schedule,
        timeZone: "Pacific/Kiritimati",
        dates: { "2099-03-06": { status: RecurrenceDateStatus.SCHEDULED } },
      },
    };
    expect(renderToStaticMarkup(<RecurringHubHeader {...props} template={remote} />)).toContain("Next Fri 7:00 pm");
    expect(convertedMarkup).toMatch(actionButton);
    expect(convertedMarkup.match(actionButton)?.[0]).not.toContain(' disabled=""');
  });
});

describe("Recurring series filters", () => {
  const ended = (date: string, accessCount: number) => ({
    ...EMPTY_RECURRENCE_TEMPLATE,
    eventData: { ...event, accessCount },
    schedule: {
      timeZone: "Australia/Sydney",
      startTime: "19:00",
      createDaysBefore: 1,
      reservedSlots: [],
      version: 1,
      dates: { [date]: { status: RecurrenceDateStatus.CREATED } },
    },
  });
  const older = ended("2000-03-06", 9);
  const newer = ended("2000-03-08", 3);
  const updating = { ...EMPTY_RECURRENCE_TEMPLATE, eventData: { ...event, accessCount: 6 } };

  it("uses the latest occurrence of each ended series for Past date sorts", () => {
    expect(filterAndSortRecurringTemplates([older, newer], DEFAULT_SEARCH, "past", SortByCategory.DATE_DESCENDING))
      .toEqual([newer, older]);
  });

  it("keeps ended and Updating series in Top Rated when the time filter permits them", () => {
    const list = [newer, updating, older];
    expect(filterAndSortRecurringTemplates(list, DEFAULT_SEARCH, "past", SortByCategory.TOP_RATED))
      .toEqual([older, newer]);
    expect(filterAndSortRecurringTemplates(list, DEFAULT_SEARCH, "all", SortByCategory.TOP_RATED))
      .toEqual([older, updating, newer]);
  });
});
