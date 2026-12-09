"use client";
import { EventId } from "@/interfaces/EventTypes";
import { EventTicketType } from "@/interfaces/EventTicketTypeTypes";
import { FulfilmentSessionType, PaymentProvider } from "@/interfaces/FulfilmentTypes";
import { EventPromosMap, PriceQuote } from "@/interfaces/PromoTypes";
import { PublicUserData } from "@/interfaces/UserTypes";
import { Logger } from "@/observability/logger";
import { isBookingMaintenanceActive } from "@/services/featureFlags";
import { getNextFulfilmentEntityUrl, initFulfilmentSession } from "@/services/src/fulfilment/fulfilmentServices";
import { getPriceQuote } from "@/services/src/promos/promosService";
import { getErrorUrl } from "@/services/src/urlUtils";
import { useRouter } from "next/navigation";
import { useEffect, useRef, useState } from "react";
import BookingCheckoutDrawer, { offersPaymentChoice } from "./BookingCheckoutDrawer";

const logger = new Logger("BookingButtonLogger");

interface BookingButtonProps {
  eventId: EventId;
  ticketCount: number;
  setLoading?: (value: boolean) => void;
  className?: string;
  bookingApprovalEnabled?: boolean;
  eventTicketType?: EventTicketType | null;
  eventPromos?: EventPromosMap;
  eventName?: string;
  organiser?: PublicUserData;
  organiserId?: string | null;
  eventDate?: string;
  supportedPaymentProviders: PaymentProvider[];
}

export default function BookingButton({
  eventId,
  ticketCount,
  setLoading,
  className = "",
  bookingApprovalEnabled = false,
  eventTicketType,
  eventPromos,
  eventName,
  organiser,
  organiserId,
  eventDate,
  supportedPaymentProviders,
}: BookingButtonProps) {
  const router = useRouter();
  const [internalLoading, setInternalLoading] = useState(false);
  const [checkoutOpen, setCheckoutOpen] = useState(false);
  const [priceQuote, setPriceQuote] = useState<PriceQuote | null>(null);
  const [quoteLoading, setQuoteLoading] = useState(false);
  const [quoteError, setQuoteError] = useState<string | null>(null);
  const quoteRequestId = useRef(0);
  const eventTicketTypeId = eventTicketType?.id ?? null;
  const checkoutUnavailable = eventTicketTypeId === null;
  const showPaymentChoice = offersPaymentChoice(eventTicketType?.price);
  const hasPromos = Boolean(eventTicketTypeId && (eventPromos?.[eventTicketTypeId]?.length ?? 0) > 0);

  useEffect(() => {
    const requestRef = quoteRequestId;
    return () => {
      requestRef.current += 1;
    };
  }, []);

  const startCheckout = async (paymentProvider: PaymentProvider) => {
    if (eventTicketTypeId === null || internalLoading || isBookingMaintenanceActive()) {
      return;
    }

    setInternalLoading(true);
    setLoading?.(true);

    try {
      const { fulfilmentSessionId } = await initFulfilmentSession({
        type: FulfilmentSessionType.CHECKOUT,
        eventId: eventId,
        numTickets: ticketCount,
        eventTicketTypeId,
        paymentProvider,
      });

      if (!fulfilmentSessionId) {
        logger.error(`Failed to initialize fulfilment session for eventId: ${eventId}`);
        router.push(getErrorUrl(new Error("Failed to initialize fulfilment session for eventId")));
        return;
      }

      const nextEntityUrl = await getNextFulfilmentEntityUrl(fulfilmentSessionId);
      if (nextEntityUrl === undefined) {
        logger.error(`No url response received for fulfilmentSessionId: ${fulfilmentSessionId}`);
        router.push(getErrorUrl(new Error("No url response received for fulfilmentSessionId")));
        return;
      }

      router.push(nextEntityUrl);
    } catch (error) {
      logger.error(`Error booking event: ${error}`);
      router.push(getErrorUrl(error));
    }
  };

  const handleBookNow = () => {
    if (checkoutUnavailable || isBookingMaintenanceActive() || internalLoading) {
      return;
    }

    if (showPaymentChoice) {
      setCheckoutOpen(true);
      if (hasPromos && eventTicketTypeId && ticketCount >= 1) {
        const requestId = ++quoteRequestId.current;
        setPriceQuote(null);
        setQuoteError(null);
        setQuoteLoading(true);
        getPriceQuote({ eventId, eventTicketTypeId, quantity: ticketCount })
          .then((quote) => {
            if (quoteRequestId.current === requestId) setPriceQuote(quote);
          })
          .catch((error) => {
            logger.error(
              `Failed to load price quote for eventId=${eventId} ticketTypeId=${eventTicketTypeId}: ${error}`
            );
            if (quoteRequestId.current === requestId) {
              setPriceQuote(null);
              setQuoteError("Could not load promo discount. Any active discount will apply at checkout.");
            }
          })
          .finally(() => {
            if (quoteRequestId.current === requestId) setQuoteLoading(false);
          });
      } else {
        quoteRequestId.current += 1;
        setPriceQuote(null);
        setQuoteError(null);
        setQuoteLoading(false);
      }
      return;
    }

    void startCheckout(PaymentProvider.STRIPE);
  };

  const closeCheckout = () => {
    if (internalLoading) {
      return;
    }
    quoteRequestId.current += 1;
    setCheckoutOpen(false);
    setPriceQuote(null);
    setQuoteLoading(false);
    setQuoteError(null);
  };

  const maintenanceActive = isBookingMaintenanceActive();
  const label = maintenanceActive ? "Booking Paused" : bookingApprovalEnabled ? "Request to Book" : "Book Now";

  return (
    <>
      <button
        type="button"
        className={`${className} disabled:opacity-50 disabled:pointer-events-none`}
        onClick={handleBookNow}
        disabled={internalLoading || maintenanceActive || checkoutUnavailable}
        aria-disabled={maintenanceActive || checkoutUnavailable}
      >
        {internalLoading && !showPaymentChoice ? "Booking..." : label}
      </button>
      {showPaymentChoice ? (
        <BookingCheckoutDrawer
          open={checkoutOpen}
          onClose={closeCheckout}
          eventName={eventName}
          organiser={organiser}
          eventDate={eventDate}
          eventTicketType={eventTicketType}
          quantity={ticketCount}
          discountCents={priceQuote?.discountCents ?? 0}
          totalCents={priceQuote?.totalCents}
          appliedPromoNames={priceQuote?.appliedPromoNames ?? []}
          quoteLoading={quoteLoading}
          quoteError={quoteError}
          supportedPaymentProviders={supportedPaymentProviders}
          bookingApprovalEnabled={bookingApprovalEnabled}
          organiserId={organiserId}
          onPay={(provider) => {
            void startCheckout(provider);
          }}
        />
      ) : null}
    </>
  );
}
