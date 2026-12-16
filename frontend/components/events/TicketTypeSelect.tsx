"use client";

import { EventTicketTypeId } from "@/interfaces/EventTicketTypeTypes";
import { EventResolvedPromosMap } from "@/interfaces/PromoTypes";
import { SortedEventTicketType } from "@/services/src/events/eventsUtils/eventTicketTypesUtils";
import { getEarlyBirdPricePreview } from "@/services/src/promos/promoFormatters";
import { getEventPriceDisplay, isFreeEvent } from "@/utilities/priceUtils";

interface TicketTypeSelectProps {
  activeTypes: SortedEventTicketType[];
  selectedTypeId: EventTicketTypeId | null;
  onChange: (value?: string) => void;
  hideVacancy: boolean;
  promosByTicketType?: EventResolvedPromosMap;
}

function formatTicketTypeOptionLabel(
  { eventTicketTypeId, eventTicketType }: SortedEventTicketType,
  hideVacancy: boolean,
  promosByTicketType?: EventResolvedPromosMap
): string {
  const soldOut = eventTicketType.vacancy === 0 ? " (Sold out)" : "";
  const earlyBirdPreview = !isFreeEvent(eventTicketType.price)
    ? getEarlyBirdPricePreview(eventTicketType.price, promosByTicketType?.[eventTicketTypeId] ?? [])
    : null;
  const displayPrice = earlyBirdPreview?.discountedUnitPriceCents ?? eventTicketType.price;
  const detail = !isFreeEvent(eventTicketType.price)
    ? ` — ${getEventPriceDisplay(displayPrice, true)}`
    : hideVacancy
      ? " — Free"
      : ` — Free · ${eventTicketType.vacancy} left`;
  return `${eventTicketType.name}${soldOut}${detail}`;
}

export default function TicketTypeSelect({
  activeTypes,
  selectedTypeId,
  onChange,
  hideVacancy,
  promosByTicketType,
}: TicketTypeSelectProps) {
  return (
    <select
      aria-label="Ticket type"
      value={selectedTypeId ?? ""}
      onChange={(event) => onChange(event.target.value)}
      className="h-11 w-full min-w-0 truncate rounded-xl border border-border bg-background px-3 text-sm font-medium"
    >
      {activeTypes.map((entry) => (
        <option key={entry.eventTicketTypeId} value={entry.eventTicketTypeId}>
          {formatTicketTypeOptionLabel(entry, hideVacancy, promosByTicketType)}
        </option>
      ))}
    </select>
  );
}
