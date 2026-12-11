"use client";

/**
 * THESIS: Tabs guide the session; Details owns the event overview; deep work opens a right drawer / bottom sheet — refuses expand-in-place and cover-in-header.
 * OWN-WORLD: Honest Clubhouse — surface canvas, Satoshi, 12px radius, yellow only on primary panel CTAs.
 * STORY: Organiser lands on Details (preview, hosts, read-only visibility), edits via panels; Registrations and Forms use the same panel grammar.
 * FIRST VIEWPORT: Quiet header (title + Event page) + peer tabs; Details two-column overview with Edit details / Change photo.
 * FORM: Luma overview-led canon; seed luma-overview-led; Comp A approved; drawers from steer.
 * FINISH: unreviewed and undocumented is unfinished; this build ends with the finish review, the verdict, and DESIGN.md
 */

import { EventHubAttendees } from "@/components/organiser/v2/event-hub/EventHubAttendees";
import { EventHubHeader } from "@/components/organiser/v2/event-hub/EventHubHeader";
import { EventHubRegistration } from "@/components/organiser/v2/event-hub/EventHubRegistration";
import { EventHubListing } from "@/components/organiser/v2/event-hub/EventHubListing";
import { EventHubNav } from "@/components/organiser/v2/event-hub/EventHubNav";
import { EventHubSettings } from "@/components/organiser/v2/event-hub/EventHubSettings";
import { EventHubSection } from "@/components/organiser/v2/event-hub/eventHubTypes";
import {
  loadRegistrationData,
  mergeOrderTicketsByOrderId,
  type RegistrationUpdateIssue,
} from "@/components/organiser/v2/event-hub/registrationLiveUpdates";
import { DASHBOARD_PATH } from "@/components/organiser/v2/welcome/welcomeOnboarding";
import { useTrackScreen } from "@/components/analytics/useTrackScreen";
import { useUser } from "@/components/utility/UserContext";
import { AnalyticsEvent, trackEvent } from "@/services/src/analytics/analyticsService";
import { tabScreenTemplate } from "@/services/src/analytics/pageTemplates";
import {
  EmptyEventData,
  EmptyEventMetadata,
  EventData,
  EventId,
  EventMetadata,
  OrderId,
  DEFAULT_MAX_TICKETS_PER_ORDER,
} from "@/interfaces/EventTypes";
import { EventTicketTypesMap } from "@/interfaces/EventTicketTypeTypes";
import { EventPromosMap } from "@/interfaces/PromoTypes";
import { Order, OrderAndTicketStatus } from "@/interfaces/OrderTypes";
import { Ticket } from "@/interfaces/TicketTypes";
import {
  getEventsMetadataByEventId,
  subscribeToEventMetadata,
} from "@/services/src/events/eventsMetadata/eventsMetadataService";
import {
  eventServiceLogger,
  getEventById,
  updateEventById,
} from "@/services/src/events/eventsService";
import { bustEventsLocalStorageCache } from "@/services/src/events/eventsUtils/getEventsUtils";
import { bustOrganiserEventsCache } from "@/services/src/organiser/organiserEventsService";
import { resolveEventInventory } from "@/services/src/events/eventsUtils/eventTicketTypesUtils";
import { clampMaxTicketsPerTransaction } from "@/services/src/events/eventsUtils/ticketLimits";
import { calculateNetSales } from "@/services/src/tickets/ticketUtils/ticketUtils";
import { Timestamp } from "firebase/firestore";
import { useParams, useRouter } from "next/navigation";
import { useCallback, useEffect, useRef, useState } from "react";

/**
 * Shared event hub body — production route + welcome twin.
 */
export function OrganiserEventHubView() {
  const params = useParams<{ id: string }>();
  const eventId = params.id as EventId;
  const router = useRouter();
  const { auth, user, userLoading } = useUser();
  const authenticatedUserId = auth.currentUser?.uid;

  const [section, setSection] = useState<EventHubSection>("Details");
  const [sectionReady, setSectionReady] = useState(true);
  useTrackScreen(tabScreenTemplate("/organiser/v2/event/[id]", section), "organiser");
  const hasAppliedPendingLandingRef = useRef(false);
  const [eventData, setEventData] = useState<EventData>(EmptyEventData);
  const [loading, setLoading] = useState(true);
  const [pauseUpdating, setPauseUpdating] = useState(false);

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
  const [eventMetadata, setEventMetadata] = useState<EventMetadata>(EmptyEventMetadata);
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
  const [eventIsActive, setEventIsActive] = useState(false);
  const [eventIsPrivate, setEventIsPrivate] = useState(false);
  const [eventTicketTypes, setEventTicketTypes] = useState<EventTicketTypesMap | undefined>(undefined);
  const [eventPromos, setEventPromos] = useState<EventPromosMap | undefined>(undefined);
  const [orderTicketsMap, setOrderTicketsMap] = useState<Map<Order, Ticket[]>>(new Map());
  const [registrationUpdateIssue, setRegistrationUpdateIssue] =
    useState<RegistrationUpdateIssue>(null);
  const loadedOrderIdsRef = useRef<Set<OrderId>>(new Set());

  useEffect(() => {
    if (userLoading) return;
    if (!authenticatedUserId || authenticatedUserId !== user.userId) return;

    let isActive = true;
    let unsubscribeMetadata: (() => void) | null = null;
    loadedOrderIdsRef.current = new Set();
    hasAppliedPendingLandingRef.current = false;
    setLoading(true);
    setSection("Details");
    setRegistrationUpdateIssue(null);

    const fetchEvent = async () => {
      try {
        const event = await getEventById(eventId);
        if (!isActive) return;

        if (event.organiserId !== authenticatedUserId) {
          router.push(DASHBOARD_PATH);
          return;
        }

        setEventData(event);
        setEventName(event.name);
        setEventStartDate(event.startDate);
        setEventEndDate(event.endDate);
        const inventory = resolveEventInventory(event);
        setEventVacancy(inventory.vacancy);
        setEventDescription(event.description);
        setEventLocation(event.location);
        setEventSport(event.sport);
        setEventPrice(inventory.price);
        setEventImage(event.image);
        setEventThumbnail(event.thumbnail);
        setEventCapacity(inventory.capacity);
        setEventPaused(event.paused);
        setEventPaymentsActive(event.paymentsActive);
        setEventRegistrationDeadline(event.registrationDeadline);
        setEventEventLink(event.eventLink ?? "");
        setEventStripeFeeToCustomer(event.stripeFeeToCustomer);
        setEventPromotionalCodesEnabled(event.promotionalCodesEnabled);
        setEventIsActive(event.isActive);
        setEventIsPrivate(event.isPrivate);
        setEventTicketTypes(event.eventTicketTypes);
        setEventPromos(event.eventPromos);
        setEventHideVacancy(event.hideVacancy);
        setEventWaitlistEnabled(event.waitlistEnabled);
        setEventBookingApprovalEnabled(event.bookingApprovalEnabled);
        setEventShowAttendeesOnEventPage(event.showAttendeesOnEventPage);
        setEventMaxTicketsPerTransaction(
          clampMaxTicketsPerTransaction(
            event.maxTicketsPerTransaction ?? DEFAULT_MAX_TICKETS_PER_ORDER,
            inventory.capacity
          )
        );
        const nextEventMetadata = await getEventsMetadataByEventId(eventId);
        const { allOrders, orderTicketsMap: nextOrderTicketsMap } =
          await loadRegistrationData(nextEventMetadata.orderIds);
        if (!isActive) return;

        setEventMetadata(nextEventMetadata);
        loadedOrderIdsRef.current = new Set(nextEventMetadata.orderIds);
        setOrderTicketsMap(nextOrderTicketsMap);

        unsubscribeMetadata = subscribeToEventMetadata(
          eventId,
          (metadata) => {
            if (!isActive) return;
            setEventMetadata(metadata);
            setRegistrationUpdateIssue((current) =>
              current === "listener" ? null : current
            );
            const newOrderIds = metadata.orderIds.filter(
              (orderId) => !loadedOrderIdsRef.current.has(orderId)
            );
            if (newOrderIds.length === 0) return;

            newOrderIds.forEach((orderId) => loadedOrderIdsRef.current.add(orderId));
            void loadRegistrationData(newOrderIds)
              .then(({ orderTicketsMap: additions }) => {
                if (!isActive) return;
                setOrderTicketsMap((current) => {
                  const currentOrderIds = new Set(
                    Array.from(current.keys(), (order) => order.orderId)
                  );
                  const unseenAdditions = new Map(
                    Array.from(additions).filter(([order]) => !currentOrderIds.has(order.orderId))
                  );
                  return mergeOrderTicketsByOrderId(current, unseenAdditions);
                });
              })
              .catch((error) => {
                if (!isActive) return;
                eventServiceLogger.error(`Error loading new event registrations: ${error}`);
                setRegistrationUpdateIssue((current) =>
                  current === "listener" ? current : "sync"
                );
              });
          },
          () => {
            if (isActive) setRegistrationUpdateIssue("listener");
          }
        );

        if (!hasAppliedPendingLandingRef.current) {
          hasAppliedPendingLandingRef.current = true;
          const hasPendingBooking = allOrders.some(
            (order) => order.status === OrderAndTicketStatus.PENDING
          );
          if (hasPendingBooking) {
            setSection("Registrations");
          }
        }

        try {
          await calculateNetSales(nextOrderTicketsMap);
        } catch (error) {
          eventServiceLogger.error(`Error calculating net sales: ${error}`);
        }
      } catch (error) {
        if (!isActive) return;
        eventServiceLogger.error(`Error fetching event for organiser v2 event hub: ${error}`);
        router.push("/error");
      } finally {
        if (isActive) setLoading(false);
      }
    };

    void fetchEvent();
    return () => {
      isActive = false;
      unsubscribeMetadata?.();
    };
  }, [
    authenticatedUserId,
    eventId,
    router,
    user.userId,
    userLoading,
  ]);

  const handleTogglePause = useCallback(async () => {
    const next = !eventPaused;
    setPauseUpdating(true);
    setEventPaused(next);
    try {
      await updateEventById(eventId, { paused: next });
      trackEvent(AnalyticsEvent.ORGANISER_EVENT_SETTING_CHANGE, { event_id: eventId, setting: "paused" });
      bustEventsLocalStorageCache();
      bustOrganiserEventsCache();
    } catch (error) {
      setEventPaused(!next);
      eventServiceLogger.error(`Failed to toggle pause on event hub: ${error}`);
    } finally {
      setPauseUpdating(false);
    }
  }, [eventId, eventPaused]);

  const handleSectionChange = (next: EventHubSection) => {
    if (next === section) return;
    setSectionReady(false);
    window.setTimeout(() => {
      setSection(next);
      setSectionReady(true);
    }, 120);
  };

  return (
    <div className="min-h-screen bg-surface text-foreground pb-8">
      <div className="bg-background border-b border-border">
        <EventHubHeader
          loading={loading}
          event={eventData}
          eventId={eventId}
          name={eventName}
          startDate={eventStartDate}
          location={eventLocation}
          paused={eventPaused}
          isActive={eventIsActive}
          onTogglePause={handleTogglePause}
          pauseUpdating={pauseUpdating}
        />

        <EventHubNav current={section} onChange={handleSectionChange} disabled={loading} />
      </div>

      <div
        data-tour="event-hub-overview"
        className={`px-4 sm:px-6 lg:px-8 max-w-6xl mx-auto pt-6 sm:pt-8 transition-opacity duration-200 ease-out ${
          sectionReady ? "opacity-100" : "opacity-0"
        }`}
      >
        {section === "Details" && (
          <EventHubListing
            loading={loading}
            eventId={eventId}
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
            isActive={eventIsActive}
            isPrivate={eventIsPrivate}
            eventTicketTypes={eventTicketTypes}
            eventPromos={eventPromos}
            orderTicketsMap={orderTicketsMap}
            setEventTicketTypes={(types) => {
              setEventTicketTypes(types);
              setEventData((prev) => ({ ...prev, eventTicketTypes: types }));
              const inventory = resolveEventInventory({ eventTicketTypes: types });
              setEventCapacity(inventory.capacity);
              setEventVacancy(inventory.vacancy);
              setEventPrice(inventory.price);
            }}
            setEventPromos={(promos) => {
              setEventPromos(promos);
              setEventData((prev) => ({ ...prev, eventPromos: promos }));
            }}
            updateData={async (id, data) => {
              await updateEventById(id, data);
              const fields = Object.keys(data);
              const imageChange =
                fields.length > 0 && fields.every((field) => field === "image" || field === "thumbnail");
              if (imageChange) {
                trackEvent(AnalyticsEvent.ORGANISER_EVENT_IMAGE_CHANGE, { event_id: id });
              } else if (fields.length > 0) {
                trackEvent(AnalyticsEvent.ORGANISER_EVENT_EDIT, { event_id: id, field: fields[0] });
              }
              bustEventsLocalStorageCache();
              bustOrganiserEventsCache();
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
            }}
          />
        )}

        {section === "Registrations" && (
          <EventHubAttendees
            eventData={eventData}
            eventMetadata={eventMetadata}
            eventId={eventId}
            orderTicketsMap={orderTicketsMap}
            setEventVacancy={setEventVacancy}
            onEventRefresh={(event) => {
              setEventData(event);
              setEventTicketTypes(event.eventTicketTypes);
              const inventory = resolveEventInventory(event);
              setEventCapacity(inventory.capacity);
              setEventVacancy(inventory.vacancy);
              setEventPrice(inventory.price);
            }}
            onRegistrationAppended={(orderId) => loadedOrderIdsRef.current.add(orderId)}
            setOrderTicketsMap={setOrderTicketsMap}
            registrationUpdateIssue={registrationUpdateIssue}
          />
        )}

        {section === "Forms" && (
          <EventHubRegistration
            eventId={eventId}
            orderTicketsMap={orderTicketsMap}
            eventTicketTypes={eventTicketTypes}
            setEventTicketTypes={(types) => {
              setEventTicketTypes(types);
              setEventData((prev) => ({ ...prev, eventTicketTypes: types }));
              const inventory = resolveEventInventory({ eventTicketTypes: types });
              setEventCapacity(inventory.capacity);
              setEventVacancy(inventory.vacancy);
              setEventPrice(inventory.price);
            }}
          />
        )}

        {section === "Settings" && (
          <EventHubSettings
            orderTicketsMap={orderTicketsMap}
            eventName={eventName}
            eventStartDate={eventStartDate}
            eventId={eventId}
            paused={eventPaused}
            setPaused={setEventPaused}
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
    </div>
  );
}
