import { ComponentProps, isValidElement, ReactElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import OrganiserRecurringHubV2Page from "@/app/(no-footer)/organiser/v2/event/recurring-events/[id]/page";
import { EmptyEventData, EventId } from "@/interfaces/EventTypes";
import { EventTicketTypeId } from "@/interfaces/EventTicketTypeTypes";
import { EMPTY_RECURRENCE_TEMPLATE, RecurrenceDateStatus, RecurrenceTemplateId } from "@/interfaces/RecurringEventTypes";
import {
  bustOrganiserEventsCache,
  getOrganiserEvents,
  tryGetOrganiserEventsFromCache,
} from "@/services/src/organiser/organiserEventsService";
import {
  createRecurrenceSession,
  getRecurrenceTemplate,
  updateRecurrenceTemplate,
} from "@/services/src/recurringEvents/recurringEventsService";
import { EventHubListing } from "../event-hub/EventHubListing";
import { EventHubPreferenceRow, EventHubSettingTile } from "../event-hub/EventHubStage";
import { runOptimisticSave, SettingsAutosaveOperation } from "../event-hub/useSettingsAutosave";
import { ConflictError } from "@/interfaces/exceptions/ConflictError";
import { RecurringTemplateDeleteButton } from "./RecurringTemplateDeleteButton";
import { RecurringHubRecurrence } from "./RecurringHubRecurrence";
import { RecurringHubSettings } from "./RecurringHubSettings";

let mockStripeReady = true;
let mockIsSaving = false;
const mockRun = jest.fn<Promise<void>, [SettingsAutosaveOperation]>();

jest.mock("@/components/utility/UserContext", () => ({
  useUser: () => ({ user: { userId: "organiser", stripeAccountActive: mockStripeReady } }),
}));

jest.mock("next/navigation", () => ({
  useParams: () => ({ id: "series-1" }),
  useRouter: () => ({ push: jest.fn() }),
  useSearchParams: () => new URLSearchParams(),
}));
jest.mock("../event-hub/EventHubListing", () => ({ EventHubListing: jest.fn(() => null) }));
jest.mock("@/components/organiser/OrganiserBreadcrumbs", () => ({ OrganiserBreadcrumbs: () => null }));
jest.mock("./RecurringTemplateDeleteButton", () => ({ RecurringTemplateDeleteButton: jest.fn(() => null) }));
jest.mock("./RecurringHubNav", () => ({ RecurringHubNav: () => null }));
jest.mock("./RecurringHubPastEvents", () => ({ RecurringHubPastEvents: () => null }));
jest.mock("./RecurringHubRecurrence", () => ({ RecurringHubRecurrence: jest.fn(() => null) }));
jest.mock("@/observability/logger", () => ({ Logger: jest.fn(() => ({ warn: jest.fn() })) }));
jest.mock("@/services/src/organiser/organiserEventsService", () => ({
  bustOrganiserEventsCache: jest.fn(),
  getOrganiserEvents: jest.fn(),
  tryGetOrganiserEventsFromCache: jest.fn(),
}));
jest.mock("@/services/src/recurringEvents/recurringEventsService", () => ({
  getRecurrenceTemplate: jest.fn(),
  getRecurrenceOverview: () => ({ status: "Active", upcoming: [] }),
  getRecurrencePatternLabel: () => "Weekly",
  updateRecurrenceTemplate: jest.fn(),
  createRecurrenceSession: jest.fn(),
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

describe("Recurring series saves", () => {
  const recurrenceTemplateId = "series-1" as RecurrenceTemplateId;
  const created = (eventId: string) => ({ status: RecurrenceDateStatus.CREATED, eventId: eventId as EventId });
  const schedule = {
    dates: { "2025-12-23": created("old-session") },
    startTime: "19:00",
    timeZone: "Australia/Sydney",
    createDaysBefore: 6,
    reservedSlots: [],
    version: 1,
  };
  const template = { ...EMPTY_RECURRENCE_TEMPLATE, recurrenceTemplateId, schedule };
  const saved = {
    ...schedule,
    version: 2,
    dates: { ...schedule.dates, "2026-12-23": created("session-1"), "2026-12-30": created("session-2") },
  };
  const refreshMessage = "Your changes were saved. Refresh the page to see them.";

  function renderSeries(blocked = "", unsaved = false) {
    jest.clearAllMocks();
    const react = jest.requireActual<typeof import("react")>("react");
    const { useState } = react;
    const effect = jest.spyOn(react, "useEffect");
    const setState = jest.fn();
    const state = jest.spyOn(react, "useState").mockImplementation((initial?: unknown) =>
      [useState<unknown>(
        initial === undefined ? template : initial === "" ? blocked : initial === false ? unsaved : initial
      )[0], setState]
    );
    try {
      const markup = renderToStaticMarkup(<OrganiserRecurringHubV2Page />);
      return { markup, load: effect.mock.calls[0][0], setState, ...jest.mocked(EventHubListing).mock.calls[0][0] };
    } finally {
      effect.mockRestore();
      state.mockRestore();
    }
  }

  it("waits for missing sessions in the organiser cache before enabling edits", async () => {
    const { load, setState } = renderSeries();
    const events = [{ ...EmptyEventData, eventId: "old-session" as EventId }];
    jest.mocked(getRecurrenceTemplate).mockResolvedValueOnce(template);
    jest.mocked(tryGetOrganiserEventsFromCache).mockReturnValueOnce([]);
    jest.mocked(getOrganiserEvents).mockResolvedValueOnce(events);

    load();
    await Promise.resolve();
    expect(setState).not.toHaveBeenCalledWith(template);
    await new Promise(setImmediate);
    expect(getOrganiserEvents).toHaveBeenCalledTimes(1);
    expect(getOrganiserEvents).toHaveBeenCalledWith("organiser", { bypassCache: true });
    expect(setState).toHaveBeenCalledWith(events);
    expect(setState).toHaveBeenCalledWith(template);
  });

  it("warns about missing session times without blocking edits when the read fails", async () => {
    const { load, setState, markup, saveBlocked } = renderSeries();
    jest.mocked(getRecurrenceTemplate).mockResolvedValueOnce(template);
    jest.mocked(tryGetOrganiserEventsFromCache).mockReturnValueOnce(null);
    jest.mocked(getOrganiserEvents).mockRejectedValueOnce(new Error("Session read failed"));

    load();
    await new Promise(setImmediate);
    expect(getOrganiserEvents).toHaveBeenCalledWith("organiser", { bypassCache: false });
    expect(setState).toHaveBeenCalledWith(template);
    expect(markup).toContain("Some session times are unavailable");
    expect(saveBlocked).toBe(false);
  });

  it.each([
    ["creates a session", true],
    ["returns no schedule", false],
  ])("clears the organiser cache when a save %s and the template reload fails", async (_case, returnsSchedule) => {
    const { eventId, updateData, setState } = renderSeries();
    jest.mocked(updateRecurrenceTemplate).mockResolvedValueOnce(returnsSchedule
      ? { recurrenceTemplateId, version: 2, schedule: saved }
      : { recurrenceTemplateId, version: null, schedule: null, warning: "PUBLICATION_INCOMPLETE" });
    jest.mocked(getRecurrenceTemplate).mockRejectedValueOnce(new Error("Template read failed"));

    await updateData!(eventId, { name: "Updated series" });

    expect(getRecurrenceTemplate).toHaveBeenCalledWith(recurrenceTemplateId);
    expect(bustOrganiserEventsCache).toHaveBeenCalledTimes(1);
    expect(setState).toHaveBeenCalledWith(refreshMessage);
    const publicationWarning = expect.stringContaining("some sessions may not be open for booking yet");
    if (returnsSchedule) {
      expect(setState).not.toHaveBeenCalledWith(publicationWarning);
    } else {
      expect(setState).toHaveBeenCalledWith(publicationWarning);
    }
  });

  it("rejects a stale reload when the save returns no version", async () => {
    const { eventId, updateData, setState } = renderSeries();
    jest.mocked(updateRecurrenceTemplate).mockResolvedValueOnce({ recurrenceTemplateId, version: null, schedule: null });
    jest.mocked(getRecurrenceTemplate).mockResolvedValueOnce(template);

    await updateData!(eventId, { name: "Updated series" });

    expect(bustOrganiserEventsCache).toHaveBeenCalledTimes(1);
    expect(setState).toHaveBeenCalledWith(refreshMessage);
  });

  it.each([0, 1, 2])("checks only new sessions when the reload includes %i of 2", async (count) => {
    const { eventId, updateData, setState } = renderSeries();
    const refreshed = { ...template, schedule: saved };
    jest.mocked(updateRecurrenceTemplate).mockResolvedValueOnce({ recurrenceTemplateId, version: 2, schedule: saved });
    jest.mocked(getRecurrenceTemplate).mockResolvedValueOnce(refreshed);
    jest.mocked(getOrganiserEvents).mockResolvedValueOnce(["session-1", "session-2"].slice(0, count)
      .map((id) => ({ ...EmptyEventData, eventId: id as EventId })));

    await updateData!(eventId, { name: "Updated series" });

    if (count === 2) {
      expect(setState).toHaveBeenCalledWith(refreshed);
      expect(bustOrganiserEventsCache).not.toHaveBeenCalled();
    } else {
      expect(bustOrganiserEventsCache).toHaveBeenCalledTimes(1);
      expect(setState).toHaveBeenCalledWith(refreshMessage);
    }
  });

  it("saves price, capacity and vacancy from the edited ticket types", async () => {
    const { onPersistTicketTypes } = renderSeries();
    const updated = { ...schedule, version: 2 };
    jest.mocked(updateRecurrenceTemplate).mockResolvedValueOnce({ recurrenceTemplateId, version: 2, schedule: updated });
    jest.mocked(getRecurrenceTemplate).mockResolvedValueOnce({ ...template, schedule: updated });
    const id = "general" as EventTicketTypeId;
    const eventTicketTypes = { [id]: { id, name: "General Admission", price: 700, capacity: 12, vacancy: 10 } };

    await onPersistTicketTypes!(eventTicketTypes);

    expect(updateRecurrenceTemplate).toHaveBeenCalledWith(recurrenceTemplateId, 1, {
      eventData: { eventTicketTypes, price: 700, capacity: 12, vacancy: 10, formId: null },
    });
    expect(getOrganiserEvents).not.toHaveBeenCalled();
  });

  it.each([
    ["The series changed. Refresh the page and try again", "This series changed after you opened it, so this change was refused. Refresh the page to see what is saved."],
    ["The series is held. Contact support", "This change was refused. You cannot change this series. Contact support."],
  ])("blocks edits after the conflict %p", async (serverMessage, shown) => {
    const { eventId, updateData, setState } = renderSeries();
    jest.mocked(updateRecurrenceTemplate).mockRejectedValueOnce(new ConflictError(serverMessage));

    await expect(updateData!(eventId, { name: "Updated series" })).rejects.toThrow(shown);

    expect(setState).toHaveBeenCalledWith(shown);
  });

  it("reloads the series and the new session after it creates one date", async () => {
    const { setState } = renderSeries();
    const refreshed = { ...template, schedule: saved };
    const events = ["session-1", "session-2"].map((id) => ({ ...EmptyEventData, eventId: id as EventId }));
    jest.mocked(createRecurrenceSession).mockResolvedValueOnce(
      { recurrenceTemplateId, version: 2, schedule: saved }
    );
    jest.mocked(getRecurrenceTemplate).mockResolvedValueOnce(refreshed);
    jest.mocked(getOrganiserEvents).mockResolvedValueOnce(events);
    const { onCreateSession } = jest.mocked(RecurringHubRecurrence).mock.calls[0][0];

    await onCreateSession(1, "2026-12-23");

    expect(createRecurrenceSession).toHaveBeenCalledWith(recurrenceTemplateId, "2026-12-23", 1);
    expect(setState).toHaveBeenCalledWith(events);
    expect(setState).toHaveBeenCalledWith(refreshed);
  });

  // Calls the page as a function, with state that lasts between calls.
  function mountPage() {
    jest.clearAllMocks();
    const react = jest.requireActual<typeof import("react")>("react");
    const state: unknown[] = [];
    let index = 0;
    let loaded = false;
    const spies = [
      jest.spyOn(react, "useState").mockImplementation((initial?: unknown) => {
        const slot = index++;
        if (!(slot in state)) {
          // The first state with no initial value is the loaded series.
          state[slot] = initial === undefined && !loaded ? template : initial;
          loaded ||= initial === undefined;
        }
        return [state[slot], (next: unknown) => {
          state[slot] = typeof next === "function" ? next(state[slot]) : next;
        }];
      }),
      jest.spyOn(react, "useEffect").mockImplementation(() => {}),
      jest.spyOn(react, "useRef").mockImplementation((initial?: unknown) => ({ current: initial })),
      jest.spyOn(react, "useCallback").mockImplementation((callback) => callback),
    ];
    const find = (node: unknown): ReactElement<ComponentProps<typeof RecurringHubRecurrence>> | undefined => {
      if (Array.isArray(node)) return node.map(find).find(Boolean);
      if (!isValidElement<{ children?: unknown }>(node)) return undefined;
      return node.type === RecurringHubRecurrence
        ? node as ReactElement<ComponentProps<typeof RecurringHubRecurrence>>
        : find(node.props.children);
    };
    const findStatus = (node: unknown): ReactElement<{ children?: unknown }> | undefined => {
      if (Array.isArray(node)) return node.map(findStatus).find(Boolean);
      if (!isValidElement<{ children?: unknown; role?: string }>(node)) return undefined;
      return node.props.role === "status" ? node : findStatus(node.props.children);
    };
    const render = () => {
      index = 0;
      return OrganiserRecurringHubV2Page();
    };
    return {
      schedule: () => find(render())!,
      status: () => findStatus(render())!,
      restore: () => spies.forEach((spy) => spy.mockRestore()),
    };
  }

  it.each(["save", "create"])("keeps the month the organiser is on after a %s", async (write) => {
    const page = mountPage();
    try {
      const updated = { ...schedule, version: 2 };
      const response = { recurrenceTemplateId, version: 2, schedule: updated };
      jest.mocked(updateRecurrenceTemplate).mockResolvedValueOnce(response);
      jest.mocked(createRecurrenceSession).mockResolvedValueOnce(response);
      jest.mocked(getRecurrenceTemplate).mockResolvedValueOnce({ ...template, schedule: updated });
      page.schedule().props.onMonthChange("2027-03");
      const before = page.schedule();

      if (write === "save") await before.props.onSave(1, {});
      else await before.props.onCreateSession(1, "2027-03-08");

      const after = page.schedule();
      expect(after.key).not.toBe(before.key);
      expect(after.props.month).toBe("2027-03");
    } finally {
      page.restore();
    }
  });

  it("says what was written until the next edit or write", async () => {
    const page = mountPage();
    try {
      const updated = { ...schedule, version: 2 };
      const response = { recurrenceTemplateId, version: 2, schedule: updated };
      // The month test leaves one unused response in each queue.
      jest.mocked(createRecurrenceSession).mockReset().mockResolvedValueOnce(response);
      jest.mocked(updateRecurrenceTemplate).mockReset().mockRejectedValueOnce(new Error("offline"));
      jest.mocked(getRecurrenceTemplate).mockReset().mockResolvedValueOnce({ ...template, schedule: updated });
      const message = () => page.status().props.children;
      const create = () => page.schedule().props.onCreateSession(1, "2027-01-08");

      expect(message()).toBeUndefined();
      await create();
      expect(message()).toBe("Session created for Friday 8 January 2027.");
      expect(page.schedule().props.focusDate).toBe("2027-01-08");

      page.schedule().props.onDateFocused();
      expect(page.schedule().props.focusDate).toBeUndefined();
      expect(message()).toBe("Session created for Friday 8 January 2027.");

      page.schedule().props.onUnsavedChange(true);
      expect(message()).toBeUndefined();

      jest.mocked(createRecurrenceSession).mockResolvedValueOnce({ ...response, version: 3 });
      jest.mocked(getRecurrenceTemplate).mockResolvedValueOnce({ ...template, schedule: { ...updated, version: 3 } });
      await page.schedule().props.onCreateSession(2, "2027-01-08");
      expect(message()).toBeDefined();
      await expect(page.schedule().props.onSave(3, {})).rejects.toThrow("offline");
      expect(message()).toBeUndefined();

      jest.mocked(updateRecurrenceTemplate).mockResolvedValueOnce({ ...response, version: 4 });
      jest.mocked(getRecurrenceTemplate).mockResolvedValueOnce({ ...template, schedule: { ...updated, version: 4 } });
      await page.schedule().props.onSave(3, {});
      expect(message()).toBe("Schedule saved.");
    } finally {
      page.restore();
    }
  });

  it("keeps the schedule draft mounted on other tabs", () => {
    const { markup } = renderSeries();
    expect(RecurringHubRecurrence).toHaveBeenCalled();
    expect(markup).toContain('<div hidden="">');
  });

  it("renders a refusal banner that can take focus", () => {
    expect(renderSeries(refreshMessage).markup).toContain('<div tabindex="-1" role="alert"');
  });

  it.each([false, true])("holds other edits while the schedule has unsaved edits: %s", (unsaved) => {
    const { markup, saveBlocked } = renderSeries("", unsaved);
    expect(saveBlocked).toBe(unsaved);
    expect(markup.includes("Save or discard your schedule changes first.")).toBe(unsaved);
  });

  it("disables template deletion until the organiser refreshes the stale page", () => {
    renderSeries(refreshMessage);
    expect(jest.mocked(RecurringTemplateDeleteButton).mock.calls[0][0].disabled).toBe(true);
  });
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
    return settingTile.mock.calls.find(([tile]) => tile.title === "Bookings on new sessions")![0];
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

  it("restores the setting and skips the generic retry on a version conflict", async () => {
    updateTemplate.mockRejectedValueOnce(new ConflictError("This series changed after you opened it, so this change was refused. Refresh the page to see what is saved."));
    renderBookingTile().onChange(false);
    const [operation] = mockRun.mock.calls[0];

    await expect(runOptimisticSave(operation)).resolves.toBe(true);
    expect(props.setPaused).toHaveBeenNthCalledWith(1, true);
    expect(props.setPaused).toHaveBeenNthCalledWith(2, false);
    expect(updateTemplate).toHaveBeenCalledTimes(1);
  });

  it.each([0, 1500])("keeps booking availability independent of Stripe for price=%i", (eventPrice) => {
    mockStripeReady = false;
    const tile = renderBookingTile({ eventPrice });
    const checkout = settingTile.mock.calls.find(([setting]) => setting.title === (eventPrice === 0 ? "Accept bookings" : "Accept payments"))![0];

    expect(tile.disabled).toBe(false);
    expect(tile.onLabel).toBe("Not paused");
    expect(checkout.disabled).toBe(true);
    expect(checkout.title).toBe(eventPrice === 0 ? "Accept bookings" : "Accept payments");
  });

  it("explains the inactive-series lock and offers schedule recovery", () => {
    const markup = renderToStaticMarkup(<RecurringHubSettings {...props} seriesStatus="inactive" />);
    const tile = settingTile.mock.calls.find(([setting]) => setting.title === "Bookings on new sessions")![0];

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
    expect(activeMarkup).toContain("Pausing bookings does not stop session creation.");
  });

  it("locks bookings with reload recovery when the series status cannot be confirmed", () => {
    const markup = renderToStaticMarkup(<RecurringHubSettings {...props} seriesStatus="unavailable" />);
    const tile = settingTile.mock.calls.find(([setting]) => setting.title === "Bookings on new sessions")![0];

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
