import { SPORTS_CONFIG } from "@/config/SportsConfig";
import { EventData } from "@/interfaces/EventTypes";
import { URL } from "@/interfaces/Types";
import EventImage from "./EventImage";
import { OrganiserPill } from "./OrganiserPill";

export default function EventBanner({ event }: { event: EventData }) {
  return (
    <header className="grid items-center gap-5 border-b border-border pb-6 md:grid-cols-[0.9fr_1.1fr] md:gap-10 md:py-9">
      <div className="min-w-0">
        <h1 className="mb-4 break-words text-3xl font-bold leading-[1.08] tracking-tight md:text-4xl lg:text-5xl xl:text-6xl">
          {event.name}
        </h1>
        <div className="flex flex-wrap items-center gap-y-2">
          <OrganiserPill organiser={event.organiser} />
          {event.sport && (
            <span className="border-l border-border pl-3 text-sm text-foreground-secondary">
              {SPORTS_CONFIG[event.sport]?.name ?? event.sport}
            </span>
          )}
        </div>
      </div>
      <div className="order-first -mx-4 overflow-hidden bg-surface md:order-last md:mx-0 md:rounded-2xl">
        <EventImage imageSrc={(event.image || event.thumbnail) as URL} />
      </div>
    </header>
  );
}
