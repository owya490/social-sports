"use client";

import { EventTicketTypeId } from "@/interfaces/EventTicketTypeTypes";
import { EventResolvedPromosMap } from "@/interfaces/PromoTypes";
import { SortedEventTicketType } from "@/services/src/events/eventsUtils/eventTicketTypesUtils";
import { getEarlyBirdPricePreview } from "@/services/src/promos/promoFormatters";
import { getEventPriceDisplay } from "@/utilities/priceUtils";
import { Listbox, ListboxButton, ListboxOption, ListboxOptions } from "@headlessui/react";
import { CheckIcon, ChevronUpDownIcon } from "@heroicons/react/24/outline";

interface TicketTypeSelectProps {
  activeTypes: SortedEventTicketType[];
  selectedTypeId: EventTicketTypeId | null;
  onChange: (value?: string) => void;
  hideVacancy: boolean;
  promosByTicketType?: EventResolvedPromosMap;
}

export default function TicketTypeSelect({
  activeTypes,
  selectedTypeId,
  onChange,
  hideVacancy,
  promosByTicketType,
}: TicketTypeSelectProps) {
  const selected = activeTypes.find((type) => type.eventTicketTypeId === selectedTypeId);
  return (
    <Listbox value={selectedTypeId ?? ""} onChange={onChange}>
      <ListboxButton className="flex min-h-9 max-w-full items-center gap-1 rounded-lg text-sm font-semibold hover:bg-surface md:px-2">
        <span className="sr-only">Ticket type, </span>
        <span className="truncate">{selected?.eventTicketType.name || "Choose ticket"}</span>
        <ChevronUpDownIcon className="h-4 w-4 shrink-0" />
      </ListboxButton>
      <ListboxOptions
        anchor="top start"
        className="z-[60] w-[min(22rem,calc(100vw-2rem))] overflow-y-auto rounded-xl border border-border bg-background p-1.5 shadow-lg [--anchor-gap:8px] [--anchor-padding:12px] focus:outline-none"
      >
        {activeTypes.map(({ eventTicketTypeId: id, eventTicketType: type }) => {
          const earlyBird = getEarlyBirdPricePreview(type.price, promosByTicketType?.[id] ?? []);
          return (
            <ListboxOption
              key={id}
              value={id}
              className="group flex cursor-pointer items-center gap-2 rounded-lg p-3 text-sm data-[focus]:bg-surface-hover data-[selected]:font-semibold"
            >
              <CheckIcon className="invisible h-4 w-4 shrink-0 group-data-[selected]:visible" />
              <div className="min-w-0 flex-1 break-words">
                {type.name}
                <div className="text-xs font-normal text-foreground-secondary">
                  {type.vacancy === 0 ? "Sold out" : !hideVacancy && `${type.vacancy} left`}
                </div>
              </div>
              <div className="text-right">
                {getEventPriceDisplay(earlyBird?.discountedUnitPriceCents ?? type.price)}
                {earlyBird && (
                  <s className="block text-xs font-normal text-foreground-secondary">
                    {getEventPriceDisplay(type.price)}
                  </s>
                )}
              </div>
            </ListboxOption>
          );
        })}
      </ListboxOptions>
    </Listbox>
  );
}
