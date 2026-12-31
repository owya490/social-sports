import { formatSeriesDate } from "@/components/organiser/v2/recurring-hub/seriesSchedule";
import { formatDateInLocalYmd } from "@/services/src/datetimeUtils";
import { Timestamp } from "firebase/firestore";
import { useEffect, useRef } from "react";

const TABLE_HEAD = ["#", "Session date"];

interface RecurringEventsPreviewTableProps {
  recurrenceDates: Timestamp[];
  /** Says when the session of a date is created. */
  createdNote: (date: Timestamp) => string;
  /** Shows a remove button on each date after the first. */
  onRemove?: (date: Timestamp) => void;
}

export const RecurringEventsPreviewTable = ({ recurrenceDates, createdNote, onRemove }: RecurringEventsPreviewTableProps) => {
  const body = useRef<HTMLTableSectionElement>(null);
  const removedIndex = useRef<number>();

  // The pressed button leaves the page, so keep the keyboard focus on the next date.
  useEffect(() => {
    if (removedIndex.current === undefined) return;
    const buttons = body.current?.querySelectorAll("button");
    if (buttons?.length) buttons[Math.min(removedIndex.current, buttons.length) - 1].focus();
    else body.current?.focus();
    removedIndex.current = undefined;
  }, [recurrenceDates.length]);

  return (
    <div className="w-full overflow-hidden overflow-y-auto max-h-96 rounded-2xl border border-border bg-background">
      <table className="w-full table-auto text-left">
        <thead>
          <tr>
            {TABLE_HEAD.map((head) => (
              <th key={head} className="border-b border-border bg-surface px-4 py-3">
                <span className="text-xs font-medium text-foreground-muted font-sans leading-none">{head}</span>
              </th>
            ))}
            {onRemove && (
              <th className="border-b border-border bg-surface px-3 py-3">
                <span className="sr-only">Remove</span>
              </th>
            )}
          </tr>
        </thead>
        <tbody ref={body} tabIndex={-1}>
          {recurrenceDates.map((date, index) => {
            const isLast = index === recurrenceDates.length - 1;
            const classes = isLast ? "px-4 py-3" : "px-4 py-3 border-b border-border";
            const label = formatSeriesDate(formatDateInLocalYmd(date.toDate()), "long");

            return (
              <tr key={date.toMillis()} className="hover:bg-surface-hover transition-colors">
                <td className={classes}>
                  <span className="text-sm text-foreground-secondary font-sans tabular-nums">{index + 1}</span>
                </td>
                <td className={classes}>
                  <span className="text-sm text-foreground font-sans">{label}</span>
                  <span className="mt-0.5 block text-xs text-foreground-muted font-sans">{createdNote(date)}</span>
                </td>
                {onRemove && (
                  <td className={`text-right ${isLast ? "px-3 py-1.5" : "px-3 py-1.5 border-b border-border"}`}>
                    {index > 0 && (
                      <button
                        type="button"
                        aria-label={`Remove ${label}`}
                        onClick={() => {
                          removedIndex.current = index;
                          onRemove(date);
                        }}
                        className="rounded-lg px-2 py-1.5 text-xs font-medium text-foreground-secondary font-sans underline-offset-2 hover:text-foreground hover:underline focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-[-2px] focus-visible:outline-focus"
                      >
                        Remove
                      </button>
                    )}
                  </td>
                )}
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
};
