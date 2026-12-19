"use client";

import { HoverList } from "@/components/organiser/v2/shared/EntityHoverPreview";
import { RecurrenceTemplate } from "@/interfaces/RecurringEventTypes";
import { timestampToEventCardDateString } from "@/services/src/datetimeUtils";
import {
  getRecurrenceOverview,
  getRecurrencePatternLabel,
} from "@/services/src/recurringEvents/recurringEventsService";
import { Timestamp } from "firebase/firestore";

type RecurringHoverBodyProps = {
  template: RecurrenceTemplate;
};

/** Schedule settings + next two dates — the glance the row cadence line cannot hold. */
export function RecurringHoverBody({ template }: RecurringHoverBodyProps) {
  const { schedule } = template;
  if (!schedule) return <p className="text-foreground-secondary">Updating</p>;

  const upcoming = getRecurrenceOverview(template).upcoming.slice(0, 2);

  return (
    <div className="space-y-2.5">
      <p className="text-foreground font-medium leading-snug">{getRecurrencePatternLabel(schedule)}</p>
      <HoverList label="Next dates">
        {upcoming.length === 0 ? (
          <p className="text-foreground-secondary">No upcoming dates in this series.</p>
        ) : (
          upcoming.map((start) => (
            <p key={start.getTime()} className="text-foreground font-medium tabular-nums">
              {timestampToEventCardDateString(Timestamp.fromDate(start))}
            </p>
          ))
        )}
      </HoverList>
    </div>
  );
}
