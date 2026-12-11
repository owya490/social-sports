"use client";

/**
 * THESIS: Tabs guide the series; Details twins the event hub overview; Past events / Recurrence / Settings are peer work — refuses legacy sidebar drilldown.
 * OWN-WORLD: Honest Clubhouse — surface canvas, Satoshi, 12px radius, yellow only on Save / Update.
 * STORY: Organiser lands on Details (preview, hosts, visibility), edits via panels; schedule and prefs stay peer-findable.
 * FIRST VIEWPORT: Quiet header (← Recurring, title, Template chip) + peer tabs; Details two-column overview.
 * FORM: Event-hub overview twin; Comp A approved; tabs mirror-plus-series; seed overview-twin.
 * FINISH: unreviewed and undocumented is unfinished; this build ends with the finish review, the verdict, and DESIGN.md
 */

import { EventHubListing } from "@/components/organiser/v2/event-hub/EventHubListing";
import { RecurringHubHeader } from "@/components/organiser/v2/recurring-hub/RecurringHubHeader";
import { RecurringHubNav } from "@/components/organiser/v2/recurring-hub/RecurringHubNav";
import { RecurringHubPastEvents } from "@/components/organiser/v2/recurring-hub/RecurringHubPastEvents";
import { RecurringHubRecurrence } from "@/components/organiser/v2/recurring-hub/RecurringHubRecurrence";
import { RecurringHubSettings } from "@/components/organiser/v2/recurring-hub/RecurringHubSettings";
import { RecurringHubSection } from "@/components/organiser/v2/recurring-hub/recurringHubTypes";
import { useTrackScreen } from "@/components/analytics/useTrackScreen";
import { useUser } from "@/components/utility/UserContext";
import { AnalyticsEvent, trackEvent } from "@/services/src/analytics/analyticsService";
import { tabScreenTemplate } from "@/services/src/analytics/pageTemplates";
import { EventTicketTypesMap } from "@/interfaces/EventTicketTypeTypes";
import { EventPromosMap } from "@/interfaces/PromoTypes";
import {
  DEFAULT_MAX_TICKETS_PER_ORDER,
  EventId,
} from "@/interfaces/EventTypes";
import { Order } from "@/interfaces/OrderTypes";
import {
  DEFAULT_RECURRENCE_FORM_DATA,
  Frequency,
  NewRecurrenceFormData,
  RecurrenceTemplateId,
} from "@/interfaces/RecurringEventTypes";
import { Ticket } from "@/interfaces/TicketTypes";
import { Logger } from "@/observability/logger";
import { clampMaxTicketsPerTransaction } from "@/services/src/events/eventsUtils/ticketLimits";
import {
  findGeneralAdmissionTicketType,
  GENERAL_TICKET_TYPE_NAME,
  resolveEventInventory,
} from "@/services/src/events/eventsUtils/eventTicketTypesUtils";
import {
  calculateRecurrenceEnded,
  getRecurrenceTemplate,
  updateRecurrenceTemplateEventData,
  updateRecurrenceTemplateRecurrenceData,
} from "@/services/src/recurringEvents/recurringEventsService";
import { extractNewRecurrenceFormDataFromRecurrenceData } from "@/services/src/recurringEvents/recurringEventsUtils";
import { Timestamp } from "firebase/firestore";
import { useParams, useRouter } from "next/navigation";
import { useEffect, useRef, useState } from "react";

const logger = new Logger("RecurringHubV2Page");
const EMPTY_ORDER_TICKETS_MAP = new Map<Order, Ticket[]>();

export default function OrganiserRecurringHubV2Page() {
  const params = useParams<{ id: string }>();
  const recurrenceTemplateId = params.id as RecurrenceTemplateId;
  const router = useRouter();
  const { user } = useUser();

  const [section, setSection] = useState<RecurringHubSection>("Details");
  const [sectionReady, setSectionReady] = useState(true);
  useTrackScreen(tabScreenTemplate("/organiser/v2/event/recurring-events/[id]", section), "organiser");
  const [loading, setLoading] = useState(true);
  const [updatingRecurrenceData, setUpdatingRecurrenceData] = useState(false);

  const [eventName, setEventName] = useState("");
  const [eventStartDate, setEventStartDate] = useState<Timestamp>(Timestamp.now());
  const [eventEndDate, setEventEndDate] = useState<Timestamp>(Timestamp.now());
  const [eventVacancy, setEventVacancy] = useState(0);
  const [eventDescription, setEventDescription] = useState("");
  const [eventLocation, setEventLocation] = useState("");
  const [eventSport, setEventSport] = useState("");
  const [eventPrice, setEventPrice] = useState(0);
  const [eventImage, setEventImage] = useState("");
  const [eventThumbnail, setEventThumbnail] = useState("");
  const [eventCapacity, setEventCapacity] = useState(0);
  const [eventPaused, setEventPaused] = useState(false);
  const [eventRegistrationDeadline, setEventRegistrationDeadline] = useState<Timestamp>(Timestamp.now());
  const [eventEventLink, setEventEventLink] = useState("");
  const [eventPaymentsActive, setEventPaymentsActive] = useState(false);
  const [eventStripeFeeToCustomer, setEventStripeFeeToCustomer] = useState(true);
  const [eventPromotionalCodesEnabled, setEventPromotionalCodesEnabled] = useState(false);
  const [eventHideVacancy, setEventHideVacancy] = useState(false);
  const [eventWaitlistEnabled, setEventWaitlistEnabled] = useState(true);
  const [eventBookingApprovalEnabled, setEventBookingApprovalEnabled] = useState(false);
  const [eventShowAttendeesOnEventPage, setEventShowAttendeesOnEventPage] = useState(false);
  const [eventMaxTicketsPerTransaction, setEventMaxTicketsPerTransaction] =
    useState(DEFAULT_MAX_TICKETS_PER_ORDER);
  const [seriesState, setSeriesState] = useState({ isActive: false, statusAvailable: false });
  const [eventIsPrivate, setEventIsPrivate] = useState(false);
  const [eventTicketTypes, setEventTicketTypes] = useState<EventTicketTypesMap | undefined>(undefined);
  const [eventPromos, setEventPromos] = useState<EventPromosMap | undefined>(undefined);
  const [frequency, setFrequency] = useState<Frequency>(Frequency.WEEKLY);
  const [pastEvents, setPastEvents] = useState<Record<string, EventId>>({});
  const [recurrenceEnded, setRecurrenceEnded] = useState(false);
  const [newRecurrenceData, setNewRecurrenceData] =
    useState<NewRecurrenceFormData>(DEFAULT_RECURRENCE_FORM_DATA);
  const [originalRecurrenceData, setOriginalRecurrenceData] = useState<NewRecurrenceFormData | null>(
    null
  );
  const [saveNotice, setSaveNotice] = useState<"success" | "error" | null>(null);
  const recurrenceSaveNoticeRequestRef = useRef(0);

  useEffect(() => {
    if (!user.userId) return;

    let isActive = true;

    const load = async () => {
      try {
        const template = await getRecurrenceTemplate(recurrenceTemplateId);
        if (!isActive) return;

        const { eventData, recurrenceData } = template;
        setEventName(eventData.name);
        setEventStartDate(eventData.startDate);
        setEventEndDate(eventData.endDate);
        const inventory = resolveEventInventory(eventData);
        setEventVacancy(inventory.vacancy);
        setEventDescription(eventData.description);
        setEventLocation(eventData.location);
        setEventSport(eventData.sport);
        setEventPrice(inventory.price);
        setEventImage(eventData.image);
        setEventThumbnail(eventData.thumbnail);
        setEventCapacity(inventory.capacity);
        setEventRegistrationDeadline(eventData.registrationDeadline);
        setEventEventLink(eventData.eventLink ?? "");
        setEventPaused(eventData.paused);
        setEventPaymentsActive(eventData.paymentsActive);
        setEventStripeFeeToCustomer(eventData.stripeFeeToCustomer);
        setEventPromotionalCodesEnabled(eventData.promotionalCodesEnabled);
        setEventHideVacancy(eventData.hideVacancy);
        setEventWaitlistEnabled(eventData.waitlistEnabled);
        setEventBookingApprovalEnabled(eventData.bookingApprovalEnabled);
        setEventShowAttendeesOnEventPage(eventData.showAttendeesOnEventPage);
        setEventIsPrivate(eventData.isPrivate);
        setEventTicketTypes(eventData.eventTicketTypes);
        setEventPromos(eventData.eventPromos);
        setEventMaxTicketsPerTransaction(
          clampMaxTicketsPerTransaction(
            eventData.maxTicketsPerTransaction ?? DEFAULT_MAX_TICKETS_PER_ORDER,
            inventory.capacity
          )
        );

        const formData = extractNewRecurrenceFormDataFromRecurrenceData(recurrenceData);
        setFrequency(recurrenceData.frequency);
        setNewRecurrenceData(formData);
        setOriginalRecurrenceData(JSON.parse(JSON.stringify(formData)));
        setPastEvents(recurrenceData.pastRecurrences || {});

        const ended = calculateRecurrenceEnded(template);
        setSeriesState({ isActive: eventData.isActive, statusAvailable: true });
        setRecurrenceEnded(ended);
        if (ended) {
          setNewRecurrenceData({ ...formData, recurrenceEnabled: false });
        }
      } catch (error) {
        if (!isActive) return;
        logger.error(`Failed to load recurrence template ${recurrenceTemplateId}: ${error}`);
        router.push("/error");
      } finally {
        if (isActive) setLoading(false);
      }
    };

    void load();
    return () => {
      isActive = false;
    };
  }, [recurrenceTemplateId, router, user.userId]);

  const handleSectionChange = (next: RecurringHubSection) => {
    if (next === section) return;
    recurrenceSaveNoticeRequestRef.current += 1;
    setSaveNotice(null);
    setSectionReady(false);
    window.setTimeout(() => {
      setSection(next);
      setSectionReady(true);
    }, 120);
  };

  const submitNewRecurrenceData = async () => {
    const requestId = recurrenceSaveNoticeRequestRef.current + 1;
    recurrenceSaveNoticeRequestRef.current = requestId;
    setUpdatingRecurrenceData(true);
    setSaveNotice(null);
    try {
      await updateRecurrenceTemplateRecurrenceData(recurrenceTemplateId, newRecurrenceData);
      trackEvent(AnalyticsEvent.ORGANISER_RECURRING_TEMPLATE_UPDATE, { field: "recurrence" });
      setOriginalRecurrenceData(JSON.parse(JSON.stringify(newRecurrenceData)));
      setFrequency(newRecurrenceData.frequency);
      try {
        const template = await getRecurrenceTemplate(recurrenceTemplateId);
        const ended = calculateRecurrenceEnded(template);
        setSeriesState({ isActive: template.eventData.isActive, statusAvailable: true });
        setRecurrenceEnded(ended);
      } catch (error) {
        logger.error(`Schedule saved but failed to refresh series status for ${recurrenceTemplateId}: ${error}`);
        setSeriesState((previous) => ({ ...previous, statusAvailable: false }));
      }
      if (recurrenceSaveNoticeRequestRef.current === requestId) {
        setSaveNotice("success");
      }
    } catch (error) {
      logger.error(`Failed to update recurrence data for ${recurrenceTemplateId}: ${error}`);
      if (recurrenceSaveNoticeRequestRef.current === requestId) {
        setSaveNotice("error");
      }
    } finally {
      setUpdatingRecurrenceData(false);
    }
  };

  const listingEventId = recurrenceTemplateId as unknown as EventId;
  const bookingStatus = !seriesState.statusAvailable
    ? "unavailable"
    : seriesState.isActive ? "active" : "inactive";

  return (
    <div className="min-h-screen bg-surface text-foreground pb-8">
      <div className="bg-background border-b border-border">
        <RecurringHubHeader
          loading={loading}
          name={eventName}
          startDate={eventStartDate}
          location={eventLocation}
          frequency={frequency}
          recurrenceTemplateId={recurrenceTemplateId}
        />
        <RecurringHubNav current={section} onChange={handleSectionChange} />
      </div>

      <div
        className={`px-4 sm:px-6 lg:px-8 max-w-6xl mx-auto pt-6 sm:pt-8 transition-opacity duration-200 ease-out ${
          sectionReady ? "opacity-100" : "opacity-0"
        }`}
      >
        {section === "Details" && (
          <EventHubListing
            loading={loading}
            eventId={listingEventId}
            eventName={eventName}
            eventStartDate={eventStartDate}
            eventEndDate={eventEndDate}
            eventDescription={eventDescription}
            eventLocation={eventLocation}
            eventSport={eventSport}
            eventCapacity={eventCapacity}
            eventVacancy={eventVacancy}
            eventPrice={eventPrice}
            eventRegistrationDeadline={eventRegistrationDeadline}
            eventEventLink={eventEventLink}
            eventImage={eventImage}
            eventThumbnail={eventThumbnail}
            isActive={seriesState.isActive}
            isPrivate={eventIsPrivate}
            eventTicketTypes={eventTicketTypes}
            eventPromos={eventPromos}
            orderTicketsMap={EMPTY_ORDER_TICKETS_MAP}
            setEventTicketTypes={(types) => {
              setEventTicketTypes(types);
              const inventory = resolveEventInventory({ eventTicketTypes: types });
              setEventCapacity(inventory.capacity);
              setEventVacancy(inventory.vacancy);
              setEventPrice(inventory.price);
            }}
            setEventPromos={setEventPromos}
            onPersistTicketTypes={async (nextTypes, nextPromos) => {
              const general = findGeneralAdmissionTicketType(nextTypes);
              const success = await updateRecurrenceTemplateEventData(recurrenceTemplateId, {
                eventTicketTypes: nextTypes,
                ...(general?.name === GENERAL_TICKET_TYPE_NAME
                  ? { formId: general.formId ?? null }
                  : {}),
                ...(nextPromos !== undefined ? { eventPromos: nextPromos } : {}),
              });
              if (!success) {
                throw new Error("Failed to update ticket types");
              }
              trackEvent(AnalyticsEvent.ORGANISER_RECURRING_TEMPLATE_UPDATE, { field: "ticket_types" });
            }}
            onPersistEventPromos={async (nextPromos) => {
              const success = await updateRecurrenceTemplateEventData(recurrenceTemplateId, {
                eventPromos: nextPromos,
              });
              if (!success) {
                throw new Error("Failed to update promos");
              }
            }}
            mode="template"
            updateData={async (id, data) => {
              await updateRecurrenceTemplateEventData(id as unknown as RecurrenceTemplateId, data);
              const fields = Object.keys(data);
              const imageChange =
                fields.length > 0 && fields.every((field) => field === "image" || field === "thumbnail");
              trackEvent(AnalyticsEvent.ORGANISER_RECURRING_TEMPLATE_UPDATE, {
                field: imageChange ? "images" : fields[0] ?? "details",
              });
              if (data.name !== undefined) setEventName(data.name);
              if (data.description !== undefined) setEventDescription(data.description);
              if (data.location !== undefined) setEventLocation(data.location);
              if (data.sport !== undefined) setEventSport(data.sport);
              if (data.startDate !== undefined) setEventStartDate(data.startDate);
              if (data.endDate !== undefined) setEventEndDate(data.endDate);
              if (data.registrationDeadline !== undefined) {
                setEventRegistrationDeadline(data.registrationDeadline);
              }
              if (data.eventLink !== undefined) setEventEventLink(data.eventLink ?? "");
              if (data.image !== undefined) setEventImage(data.image);
              if (data.thumbnail !== undefined) setEventThumbnail(data.thumbnail);
              if (data.isPrivate !== undefined) setEventIsPrivate(data.isPrivate);
              if (data.eventTicketTypes !== undefined) {
                setEventTicketTypes(data.eventTicketTypes);
                const inventory = resolveEventInventory({ eventTicketTypes: data.eventTicketTypes });
                setEventCapacity(inventory.capacity);
                setEventVacancy(inventory.vacancy);
                setEventPrice(inventory.price);
              }
            }}
          />
        )}

        {section === "Past events" && <RecurringHubPastEvents pastEvents={pastEvents} />}

        {section === "Recurrence" && (
          <RecurringHubRecurrence
            loading={loading}
            updating={updatingRecurrenceData}
            newRecurrenceData={newRecurrenceData}
            originalRecurrenceData={originalRecurrenceData}
            setNewRecurrenceData={setNewRecurrenceData}
            startDate={eventStartDate}
            submitNewRecurrenceData={submitNewRecurrenceData}
            isRecurrenceEnded={recurrenceEnded}
            capacity={eventCapacity}
          />
        )}

        {section === "Settings" && (
          <RecurringHubSettings
            loading={loading}
            recurrenceTemplateId={recurrenceTemplateId}
            paused={eventPaused}
            setPaused={setEventPaused}
            seriesStatus={bookingStatus}
            onManageSchedule={() => handleSectionChange("Recurrence")}
            paymentsActive={eventPaymentsActive}
            setPaymentsActive={setEventPaymentsActive}
            stripeFeeToCustomer={eventStripeFeeToCustomer}
            setStripeFeeToCustomer={setEventStripeFeeToCustomer}
            promotionalCodesEnabled={eventPromotionalCodesEnabled}
            setPromotionalCodesEnabled={setEventPromotionalCodesEnabled}
            hideVacancy={eventHideVacancy}
            setHideVacancy={setEventHideVacancy}
            waitlistEnabled={eventWaitlistEnabled}
            setWaitlistEnabled={setEventWaitlistEnabled}
            bookingApprovalEnabled={eventBookingApprovalEnabled}
            setBookingApprovalEnabled={setEventBookingApprovalEnabled}
            showAttendeesOnEventPage={eventShowAttendeesOnEventPage}
            setShowAttendeesOnEventPage={setEventShowAttendeesOnEventPage}
            maxTicketsPerTransaction={eventMaxTicketsPerTransaction}
            setMaxTicketsPerTransaction={setEventMaxTicketsPerTransaction}
            eventCapacity={eventCapacity}
            eventPrice={eventPrice}
          />
        )}
      </div>

      {saveNotice ? (
        <div
          role="status"
          className={`fixed left-4 right-4 sm:right-auto sm:max-w-md bottom-4 z-40 rounded-xl border px-4 py-3 text-sm font-sans shadow-sm ${
            saveNotice === "success"
              ? "border-border bg-background text-foreground"
              : "border-danger/30 bg-background text-danger"
          }`}
        >
          {saveNotice === "success"
            ? "Schedule saved."
            : "Failed to save schedule. Try again."}
          <button
            type="button"
            className="ml-3 text-xs text-foreground-muted hover:text-foreground"
            onClick={() => setSaveNotice(null)}
          >
            Dismiss
          </button>
        </div>
      ) : null}
    </div>
  );
}
