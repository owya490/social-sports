"use client";

import JoinWaitlistButton from "@/components/waitlist/JoinWaitlistButton";
import { EventData } from "@/interfaces/EventTypes";
import { EventResolvedPromosMap } from "@/interfaces/PromoTypes";
import { BOOKING_MAINTENANCE_MESSAGE, isBookingMaintenanceActive } from "@/services/featureFlags";
import { timestampToDateString } from "@/services/src/datetimeUtils";
import {
  getBuyerMaxTicketsPerTransaction,
  getTicketCountOptions,
} from "@/services/src/events/eventsUtils/ticketLimits";
import { formatGroupDealHint, getEarlyBirdPricePreview } from "@/services/src/promos/promoFormatters";
import { WAITLIST_ENABLED } from "@/services/src/waitlist/waitlistService";
import { getEventPriceDisplay, isFreeEvent } from "@/utilities/priceUtils";
import { Timestamp } from "firebase/firestore";
import { useState } from "react";
import BookingButton from "./BookingButton";
import ContactEventButton from "./ContactEventButton";
import TicketCountSelect from "./TicketCountSelect";
import TicketTypeSelect from "./TicketTypeSelect";
import { EventTicketTypeCheckout } from "./useEventTicketTypeCheckout";

interface EventPaymentProps {
  event: EventData;
  setLoading: (value: boolean) => void;
  ticketCheckout: EventTicketTypeCheckout;
  promosByTicketType: EventResolvedPromosMap;
}

const actionClass =
  "min-h-11 rounded-xl bg-foreground px-2 py-2 text-sm font-semibold text-background transition-colors hover:bg-neutral-800";

export default function EventPayment({ event, setLoading, ticketCheckout, promosByTicketType }: EventPaymentProps) {
  const {
    showTypeSelector,
    activeTypes,
    selectedTypeId,
    handleTicketTypeChange,
    effectivePrice,
    effectiveVacancy,
    selectedType,
    effectiveEventTicketTypeId,
    allCounts,
    attendeeCount,
    setAttendeeCount,
    typeSoldOut,
  } = ticketCheckout;
  const [waitlistCount, setWaitlistCount] = useState(1);
  const now = Timestamp.now();
  const maintenance = isBookingMaintenanceActive();
  const closed = now > event.registrationDeadline || event.paused;
  const finished = now > event.endDate;
  const soldOut = event.vacancy === 0 && typeSoldOut;
  const waitlist = soldOut && event.waitlistEnabled && WAITLIST_ENABLED;
  const canSelect = !maintenance && !closed && !finished && event.paymentsActive && (!soldOut || waitlist);
  const free = isFreeEvent(effectivePrice);
  const promos =
    canSelect && !free && effectiveEventTicketTypeId ? (promosByTicketType[effectiveEventTicketTypeId] ?? []) : [];
  const earlyBird = getEarlyBirdPricePreview(effectivePrice, promos);
  const groupDeal = !typeSoldOut && formatGroupDealHint(promos, attendeeCount);
  const status = maintenance
    ? ["Booking Paused", BOOKING_MAINTENANCE_MESSAGE]
    : finished
      ? ["Event Finished", "Please check with the organiser for future events."]
      : closed
        ? ["Registration Closed", "Please check with the organiser for more details."]
        : event.paymentsActive && typeSoldOut && !waitlist
          ? ["Sold Out", soldOut ? "Please check back later." : "This ticket type is sold out. Try another type."]
          : null;

  return (
    <aside
      aria-label="Booking"
      className="sticky bottom-[var(--footer-height)] z-30 mx-auto mt-6 px-2 pb-2 md:px-4 md:pb-4 lg:max-w-[1000px] lg:px-3 2xl:max-w-[1200px]"
    >
      <div className="flex max-h-[48dvh] flex-wrap items-center gap-x-3 gap-y-1 overflow-y-auto rounded-2xl border border-border bg-background px-3 py-2 shadow-[0_4px_26px_rgba(0,0,0,0.10)] md:flex-nowrap md:gap-4 md:p-4">
        <div className="mr-auto flex w-full min-w-0 flex-wrap items-center justify-between gap-x-2 md:w-auto md:flex-1 md:justify-start md:gap-x-5">
          {canSelect && showTypeSelector && (
            <div className="min-w-0 flex-1 md:flex-none md:max-w-[50%]">
              <TicketTypeSelect
                activeTypes={activeTypes}
                selectedTypeId={selectedTypeId}
                onChange={handleTicketTypeChange}
                hideVacancy={event.hideVacancy}
                promosByTicketType={waitlist ? undefined : promosByTicketType}
              />
            </div>
          )}
          <div aria-live="polite" className="flex items-baseline gap-1.5">
            <strong className="text-lg tracking-tight md:text-xl">
              {getEventPriceDisplay(earlyBird?.discountedUnitPriceCents ?? effectivePrice)}
            </strong>
            {earlyBird && <s className="text-xs text-foreground-secondary">{getEventPriceDisplay(effectivePrice)}</s>}
            {!free && earlyBird?.discountedUnitPriceCents !== 0 && (
              <span className="text-xs text-foreground-secondary">
                <span className="sr-only md:not-sr-only">AUD </span>each
              </span>
            )}
          </div>
          <div
            className="flex w-full flex-wrap gap-x-3 text-xs text-foreground-secondary empty:hidden"
            aria-live="polite"
          >
            {!event.hideVacancy && <span>{effectiveVacancy} left</span>}
            {earlyBird && <span>Early bird{earlyBird.endsAtLabel && ` until ${earlyBird.endsAtLabel}`}</span>}
            {groupDeal && <strong className="text-foreground">{groupDeal}</strong>}
          </div>
        </div>
        {status ? (
          <div role="status" className="min-w-0 text-sm">
            <p className="font-semibold">{status[0]}</p>
            <p className="text-xs text-foreground-secondary">{status[1]}</p>
          </div>
        ) : !event.paymentsActive ? (
          <ContactEventButton
            eventLink={event.eventLink}
            fallbackLink={`/user/${event.organiserId}`}
            className="!bg-foreground !text-background hover:!bg-neutral-800"
          />
        ) : (
          <div className="grid w-full grid-cols-[7rem_1fr] items-center gap-3 md:w-[19rem] md:shrink-0">
            <TicketCountSelect
              label={free ? "Booking" : waitlist ? "Attendee" : "Ticket"}
              value={waitlist ? waitlistCount : attendeeCount}
              options={
                waitlist
                  ? getTicketCountOptions(getBuyerMaxTicketsPerTransaction(event.maxTicketsPerTransaction))
                  : allCounts
              }
              onChange={waitlist ? setWaitlistCount : setAttendeeCount}
            />
            {waitlist ? (
              <>
                <JoinWaitlistButton
                  eventId={event.eventId}
                  ticketCount={waitlistCount}
                  eventTicketTypeId={effectiveEventTicketTypeId}
                  setLoading={setLoading}
                  className={actionClass}
                />
                <p className="col-span-full text-xs text-foreground-secondary">
                  Join the waitlist to hear when places open.
                </p>
              </>
            ) : (
              <BookingButton
                eventId={event.eventId}
                ticketCount={attendeeCount}
                setLoading={setLoading}
                bookingApprovalEnabled={event.bookingApprovalEnabled}
                eventTicketType={selectedType?.eventTicketType}
                eventPromos={event.eventPromos}
                eventName={event.name}
                organiser={event.organiser}
                organiserId={event.organiserId}
                eventDate={timestampToDateString(event.startDate)}
                supportedPaymentProviders={event.supportedPaymentProviders}
                className={actionClass}
              />
            )}
          </div>
        )}
      </div>
    </aside>
  );
}
