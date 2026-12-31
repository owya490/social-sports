"use client";

import { RecurringHoverBody } from "@/components/organiser/v2/recurring/RecurringHoverBody";
import {
  EntityHoverCover,
  EntityHoverPreview,
} from "@/components/organiser/v2/shared/EntityHoverPreview";
import { EntityRowThumbnail } from "@/components/organiser/v2/shared/EntityRowThumbnail";
import { EntityRowStatuses } from "@/components/organiser/v2/shared/EntityRowStatuses";
import { EventId } from "@/interfaces/EventTypes";
import { RecurrenceDateStatus, RecurrenceTemplate } from "@/interfaces/RecurringEventTypes";
import { timestampToEventCardDateString } from "@/services/src/datetimeUtils";
import {
  getRecurrenceOverview,
  getRecurrencePatternLabel,
} from "@/services/src/recurringEvents/recurringEventsService";
import { getEventPriceDisplay } from "@/utilities/priceUtils";
import { ArrowPathIcon, CalendarDaysIcon, MapPinIcon } from "@heroicons/react/24/outline";
import { Timestamp } from "firebase/firestore";
import Link from "next/link";
import Skeleton from "react-loading-skeleton";

const STATUS_STYLES = {
  Updating: "bg-surface-muted border border-border",
  Ended: "bg-surface-muted border border-border",
  Active: "bg-foreground",
  Paused: "bg-foreground-secondary",
  "All sessions created": "bg-foreground-secondary",
};

type RecurringTemplateRowProps = {
  template: RecurrenceTemplate;
  sessionStarts?: ReadonlyMap<EventId, Date>;
};

export function RecurringTemplateRow({ template, sessionStarts }: RecurringTemplateRowProps) {
  const { eventData, schedule, recurrenceTemplateId } = template;
  const thumbnailSrc = eventData.thumbnail || eventData.image;
  const { status, upcoming: [next] } = getRecurrenceOverview(template, undefined, sessionStarts);
  const dateCount = Object.values(schedule?.dates ?? {})
    .filter(({ status }) => status !== RecurrenceDateStatus.CANCELLED).length;
  const scheduleLine = schedule
    ? `${getRecurrencePatternLabel(schedule)} · ${dateCount} ${dateCount === 1 ? "date" : "dates"}`
    : "";
  const createLine = schedule && status === "Active"
    ? `creates sessions ${schedule.createDaysBefore} ${schedule.createDaysBefore === 1 ? "day" : "days"} before`
    : "";

  return (
    <EntityHoverPreview
      cover={<EntityHoverCover src={eventData.image || eventData.thumbnail} />}
      title={eventData.name}
      body={<RecurringHoverBody template={template} sessionStarts={sessionStarts} />}
      flags={eventData.formId ? "Form attached" : undefined}
    >
      <Link
        href={`/organiser/v2/event/recurring-events/${recurrenceTemplateId}`}
        className="group flex w-full items-center gap-3 p-2.5 sm:p-3 hover:bg-surface-hover transition-colors focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-[-2px] focus-visible:outline-focus"
      >
        <EntityRowThumbnail
          src={thumbnailSrc}
          className="aspect-square size-[4.25rem] sm:size-[4.75rem] self-center"
        />

        <div className="min-w-0 flex-1 py-0.5">
          <div className="flex items-start justify-between gap-3">
            <p className="min-w-0 text-sm font-semibold text-foreground font-sans line-clamp-2 break-words leading-snug">
              {eventData.name}
            </p>
            <div className="shrink-0 flex items-center gap-2">
              <span className="text-xs font-medium text-foreground-muted font-sans tabular-nums whitespace-nowrap">
                {getEventPriceDisplay(eventData.price, true)}
              </span>
              <span
                className={`h-2.5 w-2.5 rounded-full shrink-0 ${STATUS_STYLES[status]}`}
                title={status}
              />
            </div>
          </div>

          {next && (
            <p className="text-xs text-foreground-muted font-sans truncate mt-1 flex items-center gap-1">
              <CalendarDaysIcon className="inline h-3.5 w-3.5 shrink-0" aria-hidden />
              Next: {timestampToEventCardDateString(Timestamp.fromDate(next))}
            </p>
          )}
          <p className="text-xs text-foreground-muted font-sans truncate mt-0.5 flex items-center gap-1">
            <MapPinIcon className="inline h-3.5 w-3.5 shrink-0" aria-hidden />
            {eventData.location}
          </p>
          <EntityRowStatuses labels={eventData.isPrivate ? ["Private"] : []} />
          <p className="text-xs text-foreground-muted font-sans mt-1.5 flex items-start gap-1">
            <ArrowPathIcon className="inline h-3.5 w-3.5 shrink-0" aria-hidden />
            <span className="min-w-0 break-words">
              {[status, scheduleLine, createLine].filter(Boolean).join(" · ")}
            </span>
          </p>
        </div>
      </Link>
    </EntityHoverPreview>
  );
}

export function RecurringTemplateRowSkeleton() {
  return (
    <div className="flex w-full items-center gap-3 p-2.5 sm:p-3">
      <div className="aspect-square size-[4.25rem] sm:size-[4.75rem] shrink-0 self-center overflow-hidden rounded-lg">
        <Skeleton height="100%" width="100%" className="!rounded-lg !leading-none block" />
      </div>
      <div className="min-w-0 flex-1 py-0.5 space-y-2">
        <div className="flex items-start justify-between gap-3">
          <Skeleton height={14} width="62%" />
          <Skeleton height={14} width={56} />
        </div>
        <Skeleton height={12} width="55%" />
        <Skeleton height={12} width="65%" />
        <Skeleton height={12} width="70%" />
      </div>
    </div>
  );
}
