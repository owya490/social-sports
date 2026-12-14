"use client";

import { EventTicketTypeId } from "@/interfaces/EventTicketTypeTypes";
import { EventResolvedPromosMap } from "@/interfaces/PromoTypes";
import { SortedEventTicketType } from "@/services/src/events/eventsUtils/eventTicketTypesUtils";
import { getEarlyBirdPricePreview } from "@/services/src/promos/promoFormatters";
import { getEventPriceDisplay, isFreeEvent } from "@/utilities/priceUtils";
import { Option, Select } from "@material-tailwind/react";

interface TicketTypeSelectProps {
  activeTypes: SortedEventTicketType[];
  selectedTypeId: EventTicketTypeId | null;
  onChange: (value?: string) => void;
  className?: string;
  promosByTicketType?: EventResolvedPromosMap;
}

function formatTicketTypeOptionLabel(
  { eventTicketTypeId, eventTicketType }: SortedEventTicketType,
  promosByTicketType?: EventResolvedPromosMap
): string {
  const soldOut = eventTicketType.vacancy === 0 ? " (Sold out)" : "";
  const earlyBirdPreview = !isFreeEvent(eventTicketType.price)
    ? getEarlyBirdPricePreview(eventTicketType.price, promosByTicketType?.[eventTicketTypeId] ?? [])
    : null;
  const displayPrice = earlyBirdPreview?.discountedUnitPriceCents ?? eventTicketType.price;
  const detail = !isFreeEvent(eventTicketType.price)
    ? ` — ${getEventPriceDisplay(displayPrice, true)}`
    : ` — ${eventTicketType.vacancy} left`;
  return `${eventTicketType.name}${soldOut}${detail}`;
}

export default function TicketTypeSelect({
  activeTypes,
  selectedTypeId,
  onChange,
  className = "mb-4 !text-black",
  promosByTicketType,
}: TicketTypeSelectProps) {
  return (
    <div className={className}>
      <Select
        className="text-black"
        label="Ticket type"
        size="lg"
        value={selectedTypeId ?? ""}
        onChange={onChange}
        selected={() => {
          const selected = activeTypes.find((entry) => entry.eventTicketTypeId === selectedTypeId);
          return selected ? formatTicketTypeOptionLabel(selected, promosByTicketType) : undefined;
        }}
      >
        {activeTypes.map((entry) => (
          <Option key={entry.eventTicketTypeId} value={entry.eventTicketTypeId}>
            {formatTicketTypeOptionLabel(entry, promosByTicketType)}
          </Option>
        ))}
      </Select>
    </div>
  );
}
