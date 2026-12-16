import Image from "@/components/elements/AppImage";
import { OrganiserPill } from "@/components/events/OrganiserPill";
import { EventData } from "@/interfaces/EventTypes";
import {
  formatMobileDifferentDayDateTime,
  formatMobileSameDayDateTime,
  timestampToDateString,
} from "@/services/src/datetimeUtils";
import { getEventPriceDisplay } from "@/utilities/priceUtils";
import { ArrowRightIcon, CalendarDaysIcon, MapPinIcon } from "@heroicons/react/24/outline";
import Link from "next/link";

export function getFeaturedEvent(events: EventData[], now: number) {
  return events.reduce<EventData | undefined>((best, event) => {
    if (!event.isActive || event.isPrivate || event.startDate.toMillis() < now) return best;
    const difference = (event.accessCount ?? 0) - (best?.accessCount ?? 0);
    if (!best || difference > 0 || (difference === 0 && event.startDate.toMillis() < best.startDate.toMillis())) {
      return event;
    }
    return best;
  }, undefined);
}

export default function FeaturedEvent({ event }: { event: EventData }) {
  const { startDate, endDate, image, thumbnail, name, organiser, price, location } = event;
  const multiplePrices = Object.values(event.eventTicketTypes ?? {}).some((ticket) => ticket.price !== price);
  const href = `/event/${event.eventId}`;
  const formatSchedule =
    timestampToDateString(startDate) === timestampToDateString(endDate)
      ? formatMobileSameDayDateTime
      : formatMobileDifferentDayDateTime;

  return (
    <article className="grid items-center gap-5 md:grid-cols-2 md:gap-8 lg:gap-12">
      <Link href={href} aria-label={name} className="relative aspect-video overflow-hidden rounded-2xl bg-surface">
        {(image || thumbnail) && (
          <Image
            src={image || thumbnail}
            alt=""
            fill
            priority
            sizes="(min-width: 768px) 50vw, 100vw"
            className="object-cover transition-transform duration-300 motion-safe:hover:scale-105"
          />
        )}
      </Link>
      <div className="min-w-0">
        <h2 className="mb-3 break-words text-3xl font-bold leading-tight tracking-tight lg:text-4xl">
          <Link href={href}>{name}</Link>
        </h2>
        <OrganiserPill organiser={organiser} />
        <div className="my-5 space-y-2 text-sm text-foreground-secondary lg:text-base">
          <p className="flex items-start gap-3">
            <CalendarDaysIcon className="mt-0.5 h-5 w-5 shrink-0" />
            {formatSchedule(startDate, endDate)}
          </p>
          <p className="flex items-start gap-3">
            <MapPinIcon className="mt-0.5 h-5 w-5 shrink-0" />
            {location}
          </p>
        </div>
        <div className="flex items-center justify-between gap-2 border-t border-border pt-5">
          <span className="text-xl font-bold">
            {multiplePrices && "From "}
            {getEventPriceDisplay(price)}
          </span>
          <Link
            href={href}
            className="flex items-center gap-4 rounded-xl bg-foreground px-5 py-3 text-sm font-semibold text-background hover:bg-neutral-800"
          >
            View event <ArrowRightIcon className="h-4 w-4" />
          </Link>
        </div>
      </div>
    </article>
  );
}
