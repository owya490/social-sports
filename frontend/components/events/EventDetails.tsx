"use client";

import EventDescription from "@/components/events/EventDescription";
import { EventAttendees } from "@/components/events/EventAttendees";
import { EventData } from "@/interfaces/EventTypes";
import { EventPromosMap, EventResolvedPromosMap } from "@/interfaces/PromoTypes";
import { Tag } from "@/interfaces/TagTypes";
import { Logger } from "@/observability/logger";
import { getPromosForEvent } from "@/services/src/promos/promosService";
import { useEffect, useState } from "react";
import { TagGroup } from "../TagGroup";
import MobileEventPayment from "../mobile/MobileEventPayment";
import EventPayment from "./EventPayment";
import { useEventTicketTypeCheckout } from "./useEventTicketTypeCheckout";

export { DEFAULT_MAX_TICKETS_PER_ORDER } from "@/interfaces/EventTypes";

const eventDetailsLogger = new Logger("EventDetails");

function hasAttachedEventPromos(eventPromos?: EventPromosMap): boolean {
  if (!eventPromos) {
    return false;
  }
  return Object.values(eventPromos).some((entries) => Array.isArray(entries) && entries.length > 0);
}

interface EventDetailsProps {
  eventData: EventData;
  eventTags: Tag[];
  setLoading: (value: boolean) => void;
  onEffectiveVacancyChange?: (vacancy: number) => void;
  initialPromosByTicketType?: EventResolvedPromosMap;
}

export function EventDetails(props: EventDetailsProps) {
  const { eventData, eventTags, setLoading, onEffectiveVacancyChange, initialPromosByTicketType } = props;
  const [fetchedPromos, setFetchedPromos] = useState<{
    eventId: EventData["eventId"];
    promos: EventResolvedPromosMap;
  } | null>(null);

  const ticketCheckout = useEventTicketTypeCheckout({
    eventId: eventData.eventId,
    eventTicketTypes: eventData.eventTicketTypes,
    vacancy: eventData.vacancy,
    price: eventData.price,
    maxTicketsPerTransaction: eventData.maxTicketsPerTransaction,
  });

  useEffect(() => {
    onEffectiveVacancyChange?.(ticketCheckout.effectiveVacancy);
  }, [ticketCheckout.effectiveVacancy, onEffectiveVacancyChange]);

  const shouldFetchPromos =
    !initialPromosByTicketType &&
    eventData.isActive &&
    eventData.paymentsActive &&
    hasAttachedEventPromos(eventData.eventPromos);

  useEffect(() => {
    if (!shouldFetchPromos) {
      return;
    }

    let isActive = true;
    getPromosForEvent(eventData.eventId)
      .then((resolved) => {
        if (isActive) {
          setFetchedPromos({ eventId: eventData.eventId, promos: resolved });
        }
      })
      .catch((error) => {
        eventDetailsLogger.warn(`Failed to load promos for event ${eventData.eventId}: ${error}`);
        if (isActive) {
          setFetchedPromos({ eventId: eventData.eventId, promos: {} });
        }
      });

    return () => {
      isActive = false;
    };
  }, [eventData.eventId, shouldFetchPromos]);

  const promosByTicketType =
    initialPromosByTicketType ??
    (shouldFetchPromos && fetchedPromos?.eventId === eventData.eventId ? fetchedPromos.promos : {});

  return (
    <div className="flex justify-center w-full px-2 md:px-0">
      <div className="w-full md:screen-width-primary">
        <div className="lg:flex w-full gap-16">
          <div className="lg:hidden">
            <MobileEventPayment
              startDate={eventData.startDate}
              endDate={eventData.endDate}
              registrationEndDate={eventData.registrationDeadline}
              location={eventData.location}
              vacancy={eventData.vacancy}
              isPaymentsActive={eventData.paymentsActive}
              eventId={eventData.eventId}
              paused={eventData.paused}
              setLoading={setLoading}
              eventLink={eventData.eventLink}
              organiserId={eventData.organiserId}
              waitlistEnabled={eventData.waitlistEnabled}
              maxTicketsPerTransaction={eventData.maxTicketsPerTransaction}
              bookingApprovalEnabled={eventData.bookingApprovalEnabled}
              ticketCheckout={ticketCheckout}
              eventName={eventData.name}
              organiser={eventData.organiser}
              supportedPaymentProviders={eventData.supportedPaymentProviders}
              eventPromos={eventData.eventPromos}
              promosByTicketType={promosByTicketType}
            />
          </div>

          <div className="lg:w-2/3 xl:w-3/4">
            <EventDescription title={eventData.name} description={eventData.description} />
            <EventAttendees
              eventId={eventData.eventId}
              showAttendeesOnEventPage={eventData.showAttendeesOnEventPage ?? false}
            />
            <div className="flex mt-4">
              <div className="hidden lg:block">
                <TagGroup tags={eventTags} />
              </div>
            </div>
          </div>

          <div className="hidden lg:block lg:w-1/3 xl:w-1/4">
            <EventPayment
              startDate={eventData.startDate}
              endDate={eventData.endDate}
              registrationEndDate={eventData.registrationDeadline}
              location={eventData.location}
              vacancy={eventData.vacancy}
              isPaymentsActive={eventData.paymentsActive}
              eventId={eventData.eventId}
              paused={eventData.paused}
              setLoading={setLoading}
              eventLink={eventData.eventLink}
              organiserId={eventData.organiserId}
              waitlistEnabled={eventData.waitlistEnabled}
              maxTicketsPerTransaction={eventData.maxTicketsPerTransaction}
              bookingApprovalEnabled={eventData.bookingApprovalEnabled}
              ticketCheckout={ticketCheckout}
              eventName={eventData.name}
              organiser={eventData.organiser}
              supportedPaymentProviders={eventData.supportedPaymentProviders}
              eventPromos={eventData.eventPromos}
              promosByTicketType={promosByTicketType}
            />
          </div>
        </div>
      </div>
    </div>
  );
}
