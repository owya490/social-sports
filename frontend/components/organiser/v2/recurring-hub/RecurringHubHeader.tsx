"use client";

import { useOrganiserBreadcrumbTitle } from "@/components/organiser/OrganiserBreadcrumbContext";
import { OrganiserBreadcrumbs } from "@/components/organiser/OrganiserBreadcrumbs";
import { RecurringTemplateDeleteButton } from "@/components/organiser/v2/recurring-hub/RecurringTemplateDeleteButton";
import { EventId } from "@/interfaces/EventTypes";
import { RecurrenceTemplate, RecurrenceTemplateId } from "@/interfaces/RecurringEventTypes";
import {
  getRecurrenceOverview,
  getRecurrencePatternLabel,
} from "@/services/src/recurringEvents/recurringEventsService";
import Skeleton from "react-loading-skeleton";

/**
 * Quiet Luma-style header for recurrence templates — twin of EventHubHeader.
 * THESIS: Series identity in header meta; Series chip replaces Event page.
 */

function nextOccurrenceLabel(date: Date, timeZone?: string): string {
  const weekday = date.toLocaleString("en-AU", { weekday: "short", timeZone });
  const time = date.toLocaleString("en-AU", { hour: "numeric", minute: "2-digit", timeZone });
  return `Next ${weekday} ${time}`;
}

type RecurringHubHeaderProps = {
  loading: boolean;
  saveBlocked?: boolean;
  template?: RecurrenceTemplate;
  recurrenceTemplateId: RecurrenceTemplateId;
  sessionStarts?: ReadonlyMap<EventId, Date>;
};

export function RecurringHubHeader({
  loading,
  saveBlocked = false,
  template,
  recurrenceTemplateId,
  sessionStarts,
}: RecurringHubHeaderProps) {
  const name = template?.eventData.name ?? "";
  const schedule = template?.schedule;
  const next = template && getRecurrenceOverview(template, undefined, sessionStarts).upcoming[0];
  const meta = [
    schedule ? getRecurrencePatternLabel(schedule) : "Updating",
    next && nextOccurrenceLabel(next, schedule?.timeZone),
    template?.eventData.location,
  ].filter(Boolean).join(" · ");
  useOrganiserBreadcrumbTitle(loading ? null : name);

  return (
    <header className="max-w-6xl mx-auto px-4 sm:px-6 lg:px-8 pt-5 sm:pt-7 pb-3">
      <OrganiserBreadcrumbs />
      <div className="flex items-start justify-between gap-3">
        <div className="min-w-0 flex-1">
          {loading ? (
            <Skeleton height={28} width="70%" />
          ) : (
            <h1 className="font-sans text-xl sm:text-2xl font-bold text-foreground tracking-tight leading-tight break-words">
              {name}
            </h1>
          )}
          <div className="mt-1.5 text-xs text-foreground-muted font-sans">
            {loading ? <Skeleton width={240} height={14} /> : <p className="truncate">{meta}</p>}
          </div>
        </div>

        <div className="flex items-center gap-0.5 shrink-0">
          <span className="inline-flex items-center rounded-xl border border-border bg-background px-2.5 py-1.5 text-xs font-medium text-foreground-secondary font-sans">
            Series
          </span>
          <RecurringTemplateDeleteButton
            recurrenceTemplateId={recurrenceTemplateId}
            templateName={name}
            disabled={loading || !schedule || saveBlocked}
          />
        </div>
      </div>
    </header>
  );
}
