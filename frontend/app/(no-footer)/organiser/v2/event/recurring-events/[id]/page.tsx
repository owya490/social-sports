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
import { RecurringHubSettings } from "@/components/organiser/v2/recurring-hub/RecurringHubSettings";
import { SeriesReadOnlyNotice } from "@/components/organiser/v2/recurring-hub/SeriesReadOnlyNotice";
import { SeriesScheduleCalendar } from "@/components/organiser/v2/recurring-hub/SeriesScheduleCalendar";
import { RecurringHubSection } from "@/components/organiser/v2/recurring-hub/recurringHubTypes";
import { useUser } from "@/components/utility/UserContext";
import {
  DEFAULT_MAX_TICKETS_PER_ORDER,
  EmptyEventData,
  EventId,
} from "@/interfaces/EventTypes";
import { Order } from "@/interfaces/OrderTypes";
import { RecurrenceTemplate, RecurrenceTemplateId } from "@/interfaces/RecurringEventTypes";
import { Ticket } from "@/interfaces/TicketTypes";
import { Logger } from "@/observability/logger";
import { clampMaxTicketsPerTransaction } from "@/services/src/events/eventsUtils/ticketLimits";
import { resolveEventInventory } from "@/services/src/events/eventsUtils/eventTicketTypesUtils";
import { getRecurrenceTemplate } from "@/services/src/recurringEvents/recurringEventsService";
import { addMonthsClamped, dateKeyInTimeZone } from "@/services/src/recurringEvents/recurrenceDates";
import { useParams, useRouter } from "next/navigation";
import { useEffect, useState } from "react";

const logger = new Logger("RecurringHubV2Page");
const EMPTY_ORDER_TICKETS_MAP = new Map<Order, Ticket[]>();
const ignoreEdit = () => undefined;

export default function OrganiserRecurringHubV2Page() {
  const params = useParams<{ id: string }>();
  const recurrenceTemplateId = params.id as RecurrenceTemplateId;
  const router = useRouter();
  const { user } = useUser();

  const [section, setSection] = useState<RecurringHubSection>("Details");
  const [sectionReady, setSectionReady] = useState(true);
  const [loading, setLoading] = useState(true);
  const readOnly = true;
  const [loadedTemplate, setTemplate] = useState<RecurrenceTemplate>();
  const [calendarMonth, setCalendarMonth] = useState<string>();

  useEffect(() => {
    if (!user.userId) return;

    let isActive = true;

    const load = async () => {
      try {
        const template = await getRecurrenceTemplate(recurrenceTemplateId);
        if (!isActive) return;

        setTemplate(template);
        setCalendarMonth(undefined);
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
    setSectionReady(false);
    window.setTimeout(() => {
      setSection(next);
      setSectionReady(true);
    }, 120);
  };

  const template = loadedTemplate?.recurrenceTemplateId === recurrenceTemplateId ? loadedTemplate : undefined;
  const schedule = template?.schedule;
  const eventData = template?.eventData ?? EmptyEventData;
  const inventory = resolveEventInventory(eventData);
  const now = new Date();
  const currentMonth = schedule ? dateKeyInTimeZone(now, schedule.timeZone).slice(0, 7) : "";
  const month = calendarMonth ?? currentMonth;
  const listingEventId = recurrenceTemplateId as unknown as EventId;
  const bookingStatus = schedule ? (eventData.isActive ? "active" : "inactive") : "unavailable";

  return (
    <div className="min-h-screen bg-surface text-foreground pb-8">
      <div className="bg-background border-b border-border">
        <RecurringHubHeader
          loading={loading}
          template={template}
          recurrenceTemplateId={recurrenceTemplateId}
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
            isActive={eventData.isActive && !readOnly}
            isPrivate={eventData.isPrivate}
            eventTicketTypes={eventData.eventTicketTypes}
            eventPromos={eventData.eventPromos}
            orderTicketsMap={EMPTY_ORDER_TICKETS_MAP}
            setEventTicketTypes={ignoreEdit}
            setEventPromos={ignoreEdit}
            mode="template"
            updateData={() => Promise.resolve()}
          />
        )}

        {section === "Past events" && schedule && <RecurringHubPastEvents schedule={schedule} />}

        {section === "Recurrence" && schedule && (
          <SeriesScheduleCalendar
            schedule={schedule}
            sessions={[]}
            month={month}
            registrationDeadlineBeforeStartMs={
              eventData.startDate.toMillis() - eventData.registrationDeadline.toMillis()
            }
            now={now}
            readOnly={readOnly}
            onPrevMonth={() => setCalendarMonth(addMonthsClamped(`${month}-01`, -1).slice(0, 7))}
            onNextMonth={() => setCalendarMonth(addMonthsClamped(`${month}-01`, 1).slice(0, 7))}
            onToday={() => setCalendarMonth(currentMonth)}
          />
        )}

        {section === "Settings" && (
          <RecurringHubSettings
            loading={loading}
            readOnly={readOnly}
            recurrenceTemplateId={recurrenceTemplateId}
            paused={eventData.paused}
            setPaused={ignoreEdit}
            seriesStatus={bookingStatus}
            onManageSchedule={() => handleSectionChange("Recurrence")}
            paymentsActive={eventData.paymentsActive}
            setPaymentsActive={ignoreEdit}
            stripeFeeToCustomer={eventData.stripeFeeToCustomer}
            setStripeFeeToCustomer={ignoreEdit}
            promotionalCodesEnabled={eventData.promotionalCodesEnabled}
            setPromotionalCodesEnabled={ignoreEdit}
            hideVacancy={eventData.hideVacancy}
            setHideVacancy={ignoreEdit}
            waitlistEnabled={eventData.waitlistEnabled}
            setWaitlistEnabled={ignoreEdit}
            bookingApprovalEnabled={eventData.bookingApprovalEnabled}
            setBookingApprovalEnabled={ignoreEdit}
            showAttendeesOnEventPage={eventData.showAttendeesOnEventPage}
            setShowAttendeesOnEventPage={ignoreEdit}
            maxTicketsPerTransaction={clampMaxTicketsPerTransaction(
              eventData.maxTicketsPerTransaction ?? DEFAULT_MAX_TICKETS_PER_ORDER,
              inventory.capacity
            )}
            setMaxTicketsPerTransaction={ignoreEdit}
            eventCapacity={inventory.capacity}
            eventPrice={inventory.price}
          />
        )}
      </div>
    </div>
  );
}
