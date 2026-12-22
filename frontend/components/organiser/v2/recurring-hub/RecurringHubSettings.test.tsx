import { ComponentProps } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import OrganiserRecurringHubV2Page from "@/app/(no-footer)/organiser/v2/event/recurring-events/[id]/page";
import { EmptyEventData, EventId } from "@/interfaces/EventTypes";
import { Frequency, RecurrenceDateStatus, RecurrenceTemplate, RecurrenceTemplateId } from "@/interfaces/RecurringEventTypes";
import { bustOrganiserEventsCache } from "@/services/src/organiser/organiserEventsService";
import { getRecurrenceTemplate, updateRecurrenceTemplate } from "@/services/src/recurringEvents/recurringEventsService";
import { EventHubListing } from "../event-hub/EventHubListing";
import { EventHubPreferenceRow, EventHubSettingTile } from "../event-hub/EventHubStage";
import { runOptimisticSave, SettingsAutosaveOperation } from "../event-hub/useSettingsAutosave";
import { ConflictError } from "@/interfaces/exceptions/ConflictError";
import { RecurringHubSettings } from "./RecurringHubSettings";

let mockStripeReady = true;
let mockIsSaving = false;
const mockRun = jest.fn<Promise<void>, [SettingsAutosaveOperation]>();

jest.mock("@/components/utility/UserContext", () => ({
  useUser: () => ({ user: { stripeAccountActive: mockStripeReady } }),
}));

jest.mock("next/navigation", () => ({
  useParams: () => ({ id: "series-1" }),
  useRouter: () => ({ push: jest.fn() }),
}));
jest.mock("../event-hub/EventHubListing", () => ({ EventHubListing: jest.fn(() => null) }));
jest.mock("./RecurringHubHeader", () => ({ RecurringHubHeader: () => null }));
jest.mock("./RecurringHubNav", () => ({ RecurringHubNav: () => null }));
jest.mock("./RecurringHubPastEvents", () => ({ RecurringHubPastEvents: () => null }));
jest.mock("./RecurringHubRecurrence", () => ({ RecurringHubRecurrence: () => null }));
jest.mock("@/observability/logger", () => ({ Logger: jest.fn(() => ({ warn: jest.fn() })) }));
jest.mock("@/services/src/organiser/organiserEventsService", () => ({ bustOrganiserEventsCache: jest.fn() }));
jest.mock("@/services/src/recurringEvents/recurringEventsService", () => ({
  getRecurrenceTemplate: jest.fn(),
  getRecurrenceOverview: () => ({ status: "Active" }),
  updateRecurrenceTemplate: jest.fn(),
}));

jest.mock("@/services/src/waitlist/waitlistService", () => ({ WAITLIST_ENABLED: false }));

jest.mock("@/components/organiser/v2/settings/SportshubStripeIntegrationIcon", () => ({
  SportshubStripeIntegrationIcon: () => null,
}));

jest.mock("../event-hub/useSettingsAutosave", () => ({
  ...jest.requireActual("../event-hub/useSettingsAutosave"),
  useSettingsAutosave: () => ({
    status: mockIsSaving ? "saving" : "idle",
    isSaving: mockIsSaving,
    run: mockRun,
    retry: jest.fn(),
  }),
}));

jest.mock("../event-hub/EventHubStage", () => {
  const actual = jest.requireActual("../event-hub/EventHubStage");
  return {
    ...actual,
    EventHubPreferenceRow: jest.fn(actual.EventHubPreferenceRow),
    EventHubSettingTile: jest.fn(actual.EventHubSettingTile),
  };
});

const updateTemplate = jest.fn<Promise<void>, Parameters<ComponentProps<typeof RecurringHubSettings>["onSave"]>>();
const preferenceRow = jest.mocked(EventHubPreferenceRow);
const settingTile = jest.mocked(EventHubSettingTile);

it.each([
  ["creates a session", true],
  ["returns no schedule", false],
])("clears the organiser cache when a save %s and the template reload fails", async (_case, returnsSchedule) => {
  jest.clearAllMocks();
  const recurrenceTemplateId = "series-1" as RecurrenceTemplateId;
  const date = "2026-12-23";
  const schedule = {
    dates: { [date]: { status: RecurrenceDateStatus.SCHEDULED, eventId: null } },
    startTime: "19:00",
    timeZone: "Australia/Sydney",
    createDaysBefore: 6,
    reservedSlots: [],
    version: 1,
  };
  const template: RecurrenceTemplate = {
    recurrenceTemplateId,
    eventData: EmptyEventData,
    recurrenceData: {
      frequency: Frequency.WEEKLY,
      recurrenceAmount: 1,
      createDaysBefore: 6,
      recurrenceEnabled: true,
      allRecurrences: [],
      pastRecurrences: {},
    },
    schedule,
  };
  jest.mocked(updateRecurrenceTemplate).mockResolvedValueOnce(returnsSchedule ? {
    recurrenceTemplateId,
    version: 2,
    schedule: {
      ...schedule,
      version: 2,
      dates: { [date]: { status: RecurrenceDateStatus.CREATED, eventId: "session-1" as EventId } },
    },
  } : { recurrenceTemplateId, version: null, schedule: null, warning: "PUBLICATION_INCOMPLETE" });
  jest.mocked(getRecurrenceTemplate).mockRejectedValueOnce(new Error("Template read failed"));
  const react = jest.requireActual<typeof import("react")>("react");
  const { useState } = react;
  const setState = jest.fn();
  const state = jest.spyOn(react, "useState").mockImplementation((initial?: unknown) =>
    [useState<unknown>(initial === undefined ? template : initial)[0], setState]
  );
  try {
    renderToStaticMarkup(<OrganiserRecurringHubV2Page />);
  } finally {
    state.mockRestore();
  }
  const [{ eventId, updateData }] = jest.mocked(EventHubListing).mock.calls[0];

  await updateData!(eventId, { name: "Updated series" });

  expect(getRecurrenceTemplate).toHaveBeenCalledWith(recurrenceTemplateId);
  expect(bustOrganiserEventsCache).toHaveBeenCalledTimes(1);
  expect(setState).toHaveBeenCalledWith("Your changes were saved. Refresh the page to see them.");
  const publicationWarning = expect.stringContaining("some sessions may not be open for booking yet");
  if (returnsSchedule) {
    expect(setState).not.toHaveBeenCalledWith(publicationWarning);
  } else {
    expect(setState).toHaveBeenCalledWith(publicationWarning);
  }
});

describe("RecurringHubSettings booking control", () => {
  const props: ComponentProps<typeof RecurringHubSettings> = {
    loading: false,
    onSave: updateTemplate,
    paused: false,
    setPaused: jest.fn(),
    seriesStatus: "active",
    onManageSchedule: jest.fn(),
    paymentsActive: true,
    setPaymentsActive: jest.fn(),
    stripeFeeToCustomer: true,
    setStripeFeeToCustomer: jest.fn(),
    promotionalCodesEnabled: false,
    setPromotionalCodesEnabled: jest.fn(),
    hideVacancy: false,
    setHideVacancy: jest.fn(),
    waitlistEnabled: false,
    setWaitlistEnabled: jest.fn(),
    bookingApprovalEnabled: false,
    setBookingApprovalEnabled: jest.fn(),
    showAttendeesOnEventPage: false,
    setShowAttendeesOnEventPage: jest.fn(),
    maxTicketsPerTransaction: 1,
    setMaxTicketsPerTransaction: jest.fn(),
    eventCapacity: 24,
    eventPrice: 1500,
  };

  beforeEach(() => {
    jest.clearAllMocks();
    mockStripeReady = true;
    mockIsSaving = false;
    mockRun.mockResolvedValue(undefined);
    updateTemplate.mockResolvedValue(undefined);
  });

  function renderBookingTile(overrides: Partial<typeof props> = {}) {
    renderToStaticMarkup(<RecurringHubSettings {...props} {...overrides} />);
    return settingTile.mock.calls.find(([tile]) => tile.title === "Bookings on new events")![0];
  }

  it("does not show editable defaults before the template loads", () => {
    const markup = renderToStaticMarkup(<RecurringHubSettings {...props} loading />);

    expect(markup).not.toContain('role="switch"');
    expect(preferenceRow).not.toHaveBeenCalled();
    expect(settingTile).not.toHaveBeenCalled();
  });

  it.each([false, true])("persists the inverse booking switch state when paused=%s", async (paused) => {
    const tile = renderBookingTile({ paused });
    expect(tile.checked).toBe(!paused);

    tile.onChange(paused);
    const [operation] = mockRun.mock.calls[0];
    await expect(runOptimisticSave(operation)).resolves.toBe(true);

    expect(updateTemplate).toHaveBeenCalledWith({ paused: !paused });
    expect(props.setPaused).toHaveBeenCalledWith(!paused);
    expect(props.setPaymentsActive).not.toHaveBeenCalled();
  });

  it("rolls back a rejected booking update and can retry the same operation", async () => {
    updateTemplate.mockRejectedValueOnce(new Error("write failed"));
    renderBookingTile().onChange(false);
    const [operation] = mockRun.mock.calls[0];

    await expect(runOptimisticSave(operation)).resolves.toBe(false);
    expect(props.setPaused).toHaveBeenNthCalledWith(1, true);
    expect(props.setPaused).toHaveBeenNthCalledWith(2, false);

    await expect(runOptimisticSave(operation)).resolves.toBe(true);
    expect(props.setPaused).toHaveBeenLastCalledWith(true);
    expect(updateTemplate).toHaveBeenNthCalledWith(2, { paused: true });
  });

  it("keeps the optimistic setting and skips the generic retry on a version conflict", async () => {
    updateTemplate.mockRejectedValueOnce(new ConflictError("This series changed since you opened it. Refresh the page."));
    renderBookingTile().onChange(false);
    const [operation] = mockRun.mock.calls[0];

    await expect(runOptimisticSave(operation)).resolves.toBe(true);
    expect(props.setPaused).toHaveBeenCalledTimes(1);
    expect(props.setPaused).toHaveBeenCalledWith(true);
    expect(updateTemplate).toHaveBeenCalledTimes(1);
  });

  it.each([0, 1500])("keeps booking availability independent of Stripe for price=%i", (eventPrice) => {
    mockStripeReady = false;
    const tile = renderBookingTile({ eventPrice });
    const checkout = settingTile.mock.calls.find(([setting]) => setting.title === (eventPrice === 0 ? "Accept bookings" : "Accept payments"))![0];

    expect(tile.disabled).toBe(false);
    expect(checkout.disabled).toBe(true);
    expect(checkout.title).toBe(eventPrice === 0 ? "Accept bookings" : "Accept payments");
  });

  it("explains the inactive-series lock and offers schedule recovery", () => {
    const markup = renderToStaticMarkup(<RecurringHubSettings {...props} seriesStatus="inactive" />);
    const tile = settingTile.mock.calls.find(([setting]) => setting.title === "Bookings on new events")![0];

    expect(tile.locked).toBe(true);
    expect(markup).toContain("Locked");
    expect(markup).toContain("Series inactive.");
    expect(markup).toContain("Extend schedule");
    expect(markup).toContain(`aria-describedby="${tile.descriptionId}"`);
    expect(markup).toContain(`id="${tile.descriptionId}"`);

    jest.clearAllMocks();
    const activeTile = renderBookingTile({ seriesStatus: "active" });
    expect(activeTile.disabled).toBe(false);
    expect(activeTile.locked).toBe(false);
    const activeMarkup = renderToStaticMarkup(<RecurringHubSettings {...props} />);
    expect(activeMarkup).not.toContain("Extend schedule");
    expect(activeMarkup).not.toContain("Locked");
    expect(activeMarkup).toContain("Pausing bookings does not stop event creation.");
  });

  it("locks bookings with reload recovery when the series status cannot be confirmed", () => {
    const markup = renderToStaticMarkup(<RecurringHubSettings {...props} seriesStatus="unavailable" />);
    const tile = settingTile.mock.calls.find(([setting]) => setting.title === "Bookings on new events")![0];

    expect(tile.locked).toBe(true);
    expect(markup).toContain("Status unavailable.");
    expect(markup).toContain("Reload page");
    expect(markup).not.toContain("Series inactive.");
    expect(markup).not.toContain("Extend schedule");
  });

  it("blocks further changes while a settings save is in flight", () => {
    mockIsSaving = true;
    expect(renderBookingTile().disabled).toBe(true);
    expect(settingTile.mock.calls.every(([tile]) => tile.disabled)).toBe(true);
  });

  it.each(["active", "unavailable"] as const)("disables settings controls when read-only and status is %s", (seriesStatus) => {
    const markup = renderToStaticMarkup(<RecurringHubSettings {...props} readOnly seriesStatus={seriesStatus} />);

    expect(settingTile.mock.calls.every(([tile]) => tile.disabled)).toBe(true);
    expect(preferenceRow.mock.calls.every(([row]) => row.disabled)).toBe(true);
    expect(markup).toMatch(/<select[^>]* disabled=""/);
    expect(markup).not.toContain("Reload page");

    settingTile.mock.calls[0][0].onChange(false);
    expect(mockRun).not.toHaveBeenCalled();
  });
});
