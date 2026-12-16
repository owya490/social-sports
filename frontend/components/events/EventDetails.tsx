"use client";

import EventDescription from "@/components/events/EventDescription";
import { EventAttendees } from "@/components/events/EventAttendees";
import { EventData } from "@/interfaces/EventTypes";
import { EventPromosMap, EventResolvedPromosMap } from "@/interfaces/PromoTypes";
import { Tag } from "@/interfaces/TagTypes";
import { Logger } from "@/observability/logger";
import { getPromosForEvent } from "@/services/src/promos/promosService";
import { Timestamp } from "firebase/firestore";
import { useEffect, useState } from "react";
import { TagGroup } from "../TagGroup";
import EventBanner from "./EventBanner";
import EventLocationMap from "./location-map/EventLocationMap";
import RecommendedEvents from "./RecommendedEvents";
import { CalendarDaysIcon, MapPinIcon, TicketIcon } from "@heroicons/react/24/outline";
import { duration, timestampToDateString, timestampToTimeOfDay, getTimezoneShort } from "@/services/src/datetimeUtils";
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
}

export function EventDetails(props: EventDetailsProps) {
  const { eventData, eventTags, setLoading } = props;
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

  const shouldFetchPromos =
    eventData.isActive && eventData.paymentsActive && hasAttachedEventPromos(eventData.eventPromos);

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
    shouldFetchPromos && fetchedPromos?.eventId === eventData.eventId ? fetchedPromos.promos : {};

  const { startDate, endDate, location, registrationDeadline } = eventData;
  const sameDay = timestampToDateString(startDate) === timestampToDateString(endDate);
  const { hours, minutes } = duration(startDate, endDate);

  const lengthLabel = [hours && `${hours} hr`, minutes && `${minutes} min`].filter(Boolean).join(" ");

  return (
    <>
      <div className="screen-width-primary mx-auto px-4 text-foreground md:px-3">
        <EventBanner event={eventData} />
        <div className="grid gap-7 pt-7 md:grid-cols-[0.9fr_1.1fr] md:gap-10 md:pt-9">
          <div className="min-w-0 space-y-5 break-words text-sm leading-relaxed lg:text-base">
            <div className="flex gap-3">
              <CalendarDaysIcon className="mt-0.5 h-5 w-5 shrink-0" />
              <div>
                <p className="font-semibold">{startDate.toDate().toLocaleDateString("en-AU", { dateStyle: "full" })}</p>
                <p className="text-foreground-secondary">
                  {timestampToTimeOfDay(startDate)} – {!sameDay && timestampToDateString(endDate)}{" "}
                  {timestampToTimeOfDay(endDate)} {getTimezoneShort(endDate.toDate())}
                  {sameDay && lengthLabel && ` · ${lengthLabel}`}
                </p>
              </div>
            </div>
            <a
              className="flex gap-3 hover:underline underline-offset-4"
              target="_blank"
              rel="noopener noreferrer"
              href={`https://www.google.com/maps/search/?api=1&query=${encodeURIComponent(location)}`}
            >
              <MapPinIcon className="mt-0.5 h-5 w-5 shrink-0" />
              <span className="font-semibold">{location}</span>
            </a>
            <div className="flex gap-3">
              <TicketIcon className="mt-0.5 h-5 w-5 shrink-0" />
              <div>
                <p className="font-semibold">
                  {eventData.bookingApprovalEnabled ? "Organiser approval required" : "Registration"}
                </p>
                <p className="text-foreground-secondary">
                  {eventData.paused || registrationDeadline < Timestamp.now()
                    ? "Registration closed"
                    : `Closes ${timestampToTimeOfDay(registrationDeadline)}, ${timestampToDateString(registrationDeadline)}`}
                </p>
              </div>
            </div>
            {eventTags.length > 0 && (
              <div className="flex flex-wrap gap-2">
                <TagGroup tags={eventTags} size="sm" />
              </div>
            )}
          </div>
          <section className="min-w-0 border-t border-border pt-5 md:border-0 md:pt-0">
            <EventDescription description={eventData.description} />
            <EventAttendees
              eventId={eventData.eventId}
              showAttendeesOnEventPage={eventData.showAttendeesOnEventPage ?? false}
            />
          </section>
        </div>
      </div>
      <EventLocationMap location={location} locationLatLng={eventData.locationLatLng} />
      <RecommendedEvents eventData={eventData} />
      <EventPayment
        event={eventData}
        ticketCheckout={ticketCheckout}
        setLoading={setLoading}
        promosByTicketType={promosByTicketType}
      />
    </>
  );
}
