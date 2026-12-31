"use client";

/**
 * THESIS: Tabs guide the series; Details twins the event hub overview; Sessions / Recurrence / Settings are peer work — refuses legacy sidebar drilldown.
 * OWN-WORLD: Honest Clubhouse — surface canvas, Satoshi, 12px radius, yellow only on Save / Update.
 * STORY: Organiser lands on Details (preview, hosts, visibility), edits via panels; schedule and prefs stay peer-findable.
 * FIRST VIEWPORT: Quiet header (← Recurring, title, Series chip) + peer tabs; Details two-column overview.
 * FORM: Event-hub overview twin; Comp A approved; tabs mirror-plus-series; seed overview-twin.
 * FINISH: unreviewed and undocumented is unfinished; this build ends with the finish review, the verdict, and DESIGN.md
 */

import { EventHubListing } from "@/components/organiser/v2/event-hub/EventHubListing";
import { RecurringHubHeader } from "@/components/organiser/v2/recurring-hub/RecurringHubHeader";
import { RecurringHubNav } from "@/components/organiser/v2/recurring-hub/RecurringHubNav";
import { RecurringHubPastEvents } from "@/components/organiser/v2/recurring-hub/RecurringHubPastEvents";
import { RecurringHubRecurrence } from "@/components/organiser/v2/recurring-hub/RecurringHubRecurrence";
import { formatSeriesDate, SeriesSession } from "@/components/organiser/v2/recurring-hub/seriesSchedule";
import { RecurringHubSettings } from "@/components/organiser/v2/recurring-hub/RecurringHubSettings";
import { RecurringWalkthrough } from "@/components/organiser/v2/recurring-hub/RecurringWalkthrough";
import { SeriesReadOnlyNotice } from "@/components/organiser/v2/recurring-hub/SeriesReadOnlyNotice";
import { RecurringHubSection } from "@/components/organiser/v2/recurring-hub/recurringHubTypes";
import { useUser } from "@/components/utility/UserContext";
import {
  DEFAULT_MAX_TICKETS_PER_ORDER,
  EmptyEventData,
  EventId,
  EventData,
  NewEventData,
} from "@/interfaces/EventTypes";
import { Order } from "@/interfaces/OrderTypes";
import {
  RecurrenceDateKey,
  RecurrenceDateStatus,
  RecurrenceTemplate,
  RecurrenceTemplateId,
} from "@/interfaces/RecurringEventTypes";
import { Ticket } from "@/interfaces/TicketTypes";
import { Logger } from "@/observability/logger";
import { clampMaxTicketsPerTransaction } from "@/services/src/events/eventsUtils/ticketLimits";
import {
  findGeneralAdmissionTicketType,
  GENERAL_TICKET_TYPE_NAME,
  reservedSlotLimit,
  resolveEventInventory,
  syncEventAggregatesFromTicketTypes,
} from "@/services/src/events/eventsUtils/eventTicketTypesUtils";
import { ConflictError } from "@/interfaces/exceptions/ConflictError";
import {
  bustOrganiserEventsCache,
  getOrganiserEvents,
  tryGetOrganiserEventsFromCache,
} from "@/services/src/organiser/organiserEventsService";
import {
  createRecurrenceSession,
  getRecurrenceOverview,
  getRecurrenceTemplate,
  updateRecurrenceTemplate,
  UpdateRecurrenceTemplateData,
} from "@/services/src/recurringEvents/recurringEventsService";
import { useParams, useRouter, useSearchParams } from "next/navigation";
import { useCallback, useEffect, useRef, useState } from "react";

const logger = new Logger("RecurringHubV2Page");
const EMPTY_ORDER_TICKETS_MAP = new Map<Order, Ticket[]>();
const ignoreEdit = () => undefined;
const SERIES_CHANGED =
  "This series changed after you opened it, so this change was refused. Refresh the page to see what is saved.";
const SERIES_ON_HOLD = "This change was refused. You cannot change this series. Contact support.";
const SAVE_WARNINGS = {
  PUBLICATION_INCOMPLETE:
    "Your changes were saved, but some sessions may not be open for booking yet. Check today's sessions now.",
  SERIES_HELD: "Your changes were saved, but new sessions cannot open for this series. Contact support.",
  // The page reloads the series after each save and asks for a refresh when that fails.
  REFRESH_REQUIRED: "",
};

// The organiser can be far down the page when a write is refused. A stable function runs only when the banner mounts.
const focusBanner = (banner: HTMLDivElement | null) => {
  banner?.focus();
  // Safari does not always scroll to focus that a script moves. The jump is instant, so it adds no motion.
  banner?.scrollIntoView({ block: "center" });
};

function createdSessionIds(schedule: RecurrenceTemplate["schedule"]) {
  return new Set(Object.values(schedule?.dates ?? {}).flatMap(({ status, eventId }) =>
    status === RecurrenceDateStatus.CREATED && eventId ? [eventId] : []
  ));
}

export default function OrganiserRecurringHubV2Page() {
  const params = useParams<{ id: string }>();
  const recurrenceTemplateId = params.id as RecurrenceTemplateId;
  const router = useRouter();
  const { user } = useUser();

  const openRecurrence = useSearchParams().get("tab") === "Recurrence";
  const [section, setSection] = useState<RecurringHubSection>(openRecurrence ? "Recurrence" : "Details");
  const [sectionReady, setSectionReady] = useState(true);
  const [loadedTemplate, setTemplate] = useState<RecurrenceTemplate>();
  const [events, setEvents] = useState<EventData[]>([]);
  const [saveBlocked, setSaveBlocked] = useState("");
  const [saveWarning, setSaveWarning] = useState("");
  const [unsavedSchedule, setUnsavedSchedule] = useState(false);
  // A new schedule version remounts the schedule tab, which must stay on the month the organiser is on.
  const [scheduleMonth, setScheduleMonth] = useState<string>();
  // The result of the last schedule write, and the date whose session link still needs focus.
  const [scheduleStatus, setScheduleStatus] = useState<{ message: string; focusDate?: RecurrenceDateKey }>();
  const saving = useRef(false);
  const currentSeries = useRef(recurrenceTemplateId);

  const loadSessions = useCallback(async (bypassCache = false) => {
    try {
      return await getOrganiserEvents(user.userId, { bypassCache });
    } catch (error) {
      logger.warn(`Failed to load sessions for series ${recurrenceTemplateId}: ${error}`);
      return undefined;
    }
  }, [recurrenceTemplateId, user.userId]);

  useEffect(() => {
    if (!user.userId) return;

    currentSeries.current = recurrenceTemplateId;
    let isActive = true;

    const load = async () => {
      try {
        const template = await getRecurrenceTemplate(recurrenceTemplateId);
        if (!isActive) return;

        const missing = createdSessionIds(template.schedule);
        const cached = missing.size ? tryGetOrganiserEventsFromCache(user.userId) : null;
        cached?.forEach(({ eventId }) => missing.delete(eventId));
        const sessions = missing.size ? await loadSessions(Boolean(cached)) : cached;
        if (!isActive) return;

        setEvents(sessions ?? cached ?? []);
        setTemplate(template);
        setSaveBlocked("");
        setSaveWarning("");
        setScheduleStatus(undefined);
      } catch (error) {
        if (!isActive) return;
        logger.error(`Failed to load recurrence template ${recurrenceTemplateId}: ${error}`);
        router.push("/error");
      }
    };

    void load();
    return () => {
      isActive = false;
    };
  }, [loadSessions, recurrenceTemplateId, router, user.userId]);

  const handleUnsavedChange = useCallback((unsaved: boolean) => {
    setUnsavedSchedule(unsaved);
    if (unsaved) setScheduleStatus(undefined);
  }, []);

  const handleSectionChange = (next: RecurringHubSection) => {
    if (next === section || saving.current) return;
    setSectionReady(false);
    window.setTimeout(() => {
      if (!saving.current) setSection(next);
      setSectionReady(true);
    }, 120);
  };

  const template = loadedTemplate?.recurrenceTemplateId === recurrenceTemplateId ? loadedTemplate : undefined;
  const loading = !template;
  const schedule = template?.schedule;
  const eventData = template?.eventData ?? EmptyEventData;
  const inventory = resolveEventInventory(eventData);
  const readOnly = !schedule || Boolean(saveBlocked);
  const createdIds = createdSessionIds(schedule);
  const sessions: SeriesSession[] = events.filter((event) => createdIds.has(event.eventId))
    .map((event) => ({ eventId: event.eventId, name: event.name, start: event.startDate.toDate() }));
  const sessionStarts = new Map(sessions.map((session) => [session.eventId, session.start]));
  const listingEventId = recurrenceTemplateId as unknown as EventId;
  const bookingStatus = schedule && template
    ? (getRecurrenceOverview(template, undefined, sessionStarts).status === "Ended" ? "inactive" : "active")
    : "unavailable";

  const writeSeries = async (version: number, send: () => ReturnType<typeof updateRecurrenceTemplate>) => {
    if (saveBlocked) throw new ConflictError(saveBlocked);
    if (saving.current) throw new Error("A series save is already in progress.");
    saving.current = true;
    setScheduleStatus(undefined);
    try {
      const result = await send();
      if (currentSeries.current === recurrenceTemplateId) {
        setSaveWarning(result.warning ? SAVE_WARNINGS[result.warning] : "");
      }
      let savedSchedule = result.schedule;
      // Without a schedule the new sessions are unknown, so assume there are some.
      const needsSessionReload = (loadedIds?: Set<EventId>) => !savedSchedule ||
        Object.values(savedSchedule.dates).some(({ status, eventId }) =>
          status === RecurrenceDateStatus.CREATED && eventId && !createdIds.has(eventId) && !loadedIds?.has(eventId)
        );
      try {
        const refreshed = await getRecurrenceTemplate(recurrenceTemplateId);
        if (!refreshed.schedule || refreshed.schedule.version < (result.version ?? version + 1)) {
          throw new Error("The saved version is not available yet.");
        }
        if (currentSeries.current !== recurrenceTemplateId) return;
        savedSchedule = refreshed.schedule;
        if (needsSessionReload()) {
          const refreshedEvents = await loadSessions(true);
          if (!refreshedEvents || needsSessionReload(new Set(refreshedEvents.map((event) => event.eventId)))) {
            throw new Error("The saved sessions are not available yet.");
          }
          if (currentSeries.current === recurrenceTemplateId) setEvents(refreshedEvents);
        }
        if (currentSeries.current === recurrenceTemplateId) setTemplate(refreshed);
      } catch (error) {
        if (needsSessionReload()) bustOrganiserEventsCache();
        logger.warn(`Failed to reload saved series ${recurrenceTemplateId}: ${error}`);
        if (currentSeries.current === recurrenceTemplateId) {
          setTemplate((current) => current ? { ...current, schedule: result.schedule ?? current.schedule } : current);
          setSaveBlocked("Your changes were saved. Refresh the page to see them.");
        }
      }
    } catch (error) {
      if (error instanceof ConflictError) {
        // The server uses one status for a stale version and for a held series. A refresh cannot fix the second.
        const message = error.message.includes("Contact support") ? SERIES_ON_HOLD : SERIES_CHANGED;
        if (currentSeries.current === recurrenceTemplateId) setSaveBlocked(message);
        throw new ConflictError(message);
      }
      throw error;
    } finally {
      saving.current = false;
    }
  };

  const save = (version: number, changes: UpdateRecurrenceTemplateData) =>
    writeSeries(version, () => updateRecurrenceTemplate(recurrenceTemplateId, version, changes));

  const saveSchedule = async (version: number, changes: UpdateRecurrenceTemplateData) => {
    await save(version, changes);
    if (currentSeries.current !== recurrenceTemplateId) return;
    setScheduleStatus({ message: "Schedule saved." });
  };

  const createSession = async (version: number, date: RecurrenceDateKey) => {
    await writeSeries(version, () => createRecurrenceSession(recurrenceTemplateId, date, version));
    if (currentSeries.current !== recurrenceTemplateId) return;
    setScheduleStatus({ message: `Session created for ${formatSeriesDate(date, "long")}.`, focusDate: date });
  };

  const saveEventData = (data: Partial<NewEventData>) => {
    if (!schedule) throw new Error("This series is being updated.");
    // New sessions still read inventory fields from the base event.
    return save(schedule.version, { eventData: { ...inventory, ...data } });
  };

  const setLocal = <K extends keyof NewEventData,>(key: K, value: NewEventData[K]) => {
    setTemplate((current) => current && { ...current, eventData: { ...current.eventData, [key]: value } });
  };

  return (
    <div className="min-h-screen bg-surface text-foreground pb-8">
      <div className="bg-background border-b border-border">
        <RecurringHubHeader
          loading={loading}
          saveBlocked={Boolean(saveBlocked)}
          template={template}
          recurrenceTemplateId={recurrenceTemplateId}
          sessionStarts={sessionStarts}
        />
        <RecurringHubNav current={section} onChange={handleSectionChange} />
      </div>

      <div
        className={`px-4 sm:px-6 lg:px-8 max-w-6xl mx-auto pt-6 sm:pt-8 transition-opacity duration-200 ease-out ${
          sectionReady ? "opacity-100" : "opacity-0"
        }`}
      >
        {!loading && template && !schedule && (
          <div className="mb-4">
            <SeriesReadOnlyNotice onRefresh={() => window.location.reload()} />
          </div>
        )}
        {!saveBlocked && sessionStarts.size < createdIds.size && (
          <div role="alert" className="mb-4 rounded-xl border border-border bg-background px-4 py-3 text-sm">
            Some session times are unavailable. Check for moved sessions before you add dates.
          </div>
        )}
        {saveBlocked && (
          <div ref={focusBanner} tabIndex={-1} role="alert"
            className="mb-4 rounded-xl border border-border bg-background px-4 py-3 text-sm">
            {saveBlocked}{" "}
            <button type="button" className="underline" onClick={() => window.location.reload()}>Refresh</button>
          </div>
        )}
        {saveWarning && (
          <div role="alert" className="mb-4 rounded-xl border border-border bg-background px-4 py-3 text-sm">
            {saveWarning}
          </div>
        )}
        {unsavedSchedule && !saveBlocked && section !== "Recurrence" && (
          // Another save raises the series version, which would discard the schedule draft.
          <div role="alert" className="mb-4 rounded-xl border border-border bg-background px-4 py-3 text-sm">
            Save or discard your schedule changes first.{" "}
            <button type="button" className="underline" onClick={() => handleSectionChange("Recurrence")}>
              Open Recurrence
            </button>
          </div>
        )}
        {section === "Details" && (
          <EventHubListing
            loading={loading}
            eventId={listingEventId}
            eventName={eventData.name}
            eventStartDate={eventData.startDate}
            eventEndDate={eventData.endDate}
            eventDescription={eventData.description}
            eventLocation={eventData.location}
            eventSport={eventData.sport}
            eventCapacity={inventory.capacity}
            eventVacancy={inventory.vacancy}
            eventPrice={inventory.price}
            eventRegistrationDeadline={eventData.registrationDeadline}
            eventEventLink={eventData.eventLink ?? ""}
            eventImage={eventData.image}
            eventThumbnail={eventData.thumbnail}
            isActive={Boolean(schedule)}
            saveBlocked={Boolean(saveBlocked) || unsavedSchedule}
            isPrivate={eventData.isPrivate}
            eventTicketTypes={eventData.eventTicketTypes}
            eventPromos={eventData.eventPromos}
            orderTicketsMap={EMPTY_ORDER_TICKETS_MAP}
            setEventTicketTypes={ignoreEdit}
            setEventPromos={ignoreEdit}
            mode="template"
            updateData={(_id, data) => saveEventData(data)}
            onPersistTicketTypes={(eventTicketTypes, eventPromos) => {
              const general = findGeneralAdmissionTicketType(eventTicketTypes);
              return saveEventData({
                eventTicketTypes,
                ...syncEventAggregatesFromTicketTypes(eventTicketTypes),
                ...(general?.name === GENERAL_TICKET_TYPE_NAME ? { formId: general.formId ?? null } : {}),
                ...(eventPromos === undefined ? {} : { eventPromos }),
              });
            }}
            onPersistEventPromos={(eventPromos) => saveEventData({ eventPromos })}
          />
        )}

        {section === "Sessions" && template && schedule && (
          <RecurringHubPastEvents
            schedule={schedule}
            sessions={sessions}
            sessionDurationMs={template.eventData.endDate.toMillis() - template.eventData.startDate.toMillis()}
            onOpenRecurrence={() => handleSectionChange("Recurrence")}
          />
        )}

        {section === "Recurrence" && schedule && !saveBlocked && <RecurringWalkthrough />}

        {template && schedule && (
          // Stays mounted so that a tab change keeps unsaved edits. A new version starts a new draft.
          <div hidden={section !== "Recurrence"}>
            <RecurringHubRecurrence
              key={`${recurrenceTemplateId}-${schedule.version}`}
              template={{ ...template, schedule }}
              sessions={sessions}
              sessionStarts={sessionStarts}
              capacity={reservedSlotLimit(eventData.eventTicketTypes)}
              readOnly={readOnly}
              onSave={saveSchedule}
              onCreateSession={createSession}
              month={scheduleMonth}
              onMonthChange={setScheduleMonth}
              onUnsavedChange={handleUnsavedChange}
              focusDate={scheduleStatus?.focusDate}
              onDateFocused={() => setScheduleStatus((status) => status && { message: status.message })}
            />
            {/* Always on the page, so that a screen reader announces each new message. */}
            <p role="status" className={scheduleStatus
              ? "sticky bottom-4 z-10 mt-4 rounded-lg border border-border bg-background px-3 py-2 text-sm"
              : "sr-only"}>
              {scheduleStatus?.message}
            </p>
          </div>
        )}

        {section === "Settings" && (
          <RecurringHubSettings
            loading={loading}
            readOnly={readOnly || unsavedSchedule}
            onSave={saveEventData}
            paused={eventData.paused}
            setPaused={(value) => setLocal("paused", value)}
            seriesStatus={bookingStatus}
            onManageSchedule={() => handleSectionChange("Recurrence")}
            paymentsActive={eventData.paymentsActive}
            setPaymentsActive={(value) => setLocal("paymentsActive", value)}
            stripeFeeToCustomer={eventData.stripeFeeToCustomer}
            setStripeFeeToCustomer={(value) => setLocal("stripeFeeToCustomer", value)}
            promotionalCodesEnabled={eventData.promotionalCodesEnabled}
            setPromotionalCodesEnabled={(value) => setLocal("promotionalCodesEnabled", value)}
            hideVacancy={eventData.hideVacancy}
            setHideVacancy={(value) => setLocal("hideVacancy", value)}
            waitlistEnabled={eventData.waitlistEnabled}
            setWaitlistEnabled={(value) => setLocal("waitlistEnabled", value)}
            bookingApprovalEnabled={eventData.bookingApprovalEnabled}
            setBookingApprovalEnabled={(value) => setLocal("bookingApprovalEnabled", value)}
            showAttendeesOnEventPage={eventData.showAttendeesOnEventPage}
            setShowAttendeesOnEventPage={(value) => setLocal("showAttendeesOnEventPage", value)}
            maxTicketsPerTransaction={clampMaxTicketsPerTransaction(
              eventData.maxTicketsPerTransaction ?? DEFAULT_MAX_TICKETS_PER_ORDER,
              inventory.capacity
            )}
            setMaxTicketsPerTransaction={(value) => setLocal("maxTicketsPerTransaction", value)}
            eventCapacity={inventory.capacity}
            eventPrice={inventory.price}
          />
        )}
      </div>
    </div>
  );
}
