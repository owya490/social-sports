"use client";

import { EventHubGhostButton } from "@/components/organiser/v2/event-hub/EventHubStage";
import { RecurrenceDateKey } from "@/interfaces/RecurringEventTypes";
import { FormEvent, useState } from "react";
import { formatSeriesDate } from "./seriesSchedule";

// On a phone, a new message can be below the screen or behind the unsaved bar.
const showMessage = (message: HTMLParagraphElement | null) => message?.scrollIntoView({ block: "nearest" });

export function SeriesRescheduleForm({ date, min, max, disabled, onMove, onKeep }: {
  date: RecurrenceDateKey;
  min: RecurrenceDateKey;
  max?: RecurrenceDateKey;
  disabled: boolean;
  /** Returns the reason when the date cannot move. */
  onMove: (newDate: string) => string | undefined;
  onKeep: () => void;
}) {
  const [newDate, setNewDate] = useState("");
  // The count makes a repeated message a new one, so that a screen reader says it again.
  const [refusal, setRefusal] = useState<{ text: string; count: number }>();
  const longDate = formatSeriesDate(date, "long");
  const refusalId = `series-reschedule-${date}`;

  function submit(event: FormEvent) {
    event.preventDefault();
    const text = onMove(newDate);
    if (text !== undefined) setRefusal((current) => ({ text, count: (current?.count ?? 0) + 1 }));
  }

  return (
    <form
      noValidate
      aria-label={`Reschedule ${longDate}`}
      className="basis-full"
      onSubmit={submit}
      onKeyDown={(event) => {
        if (event.key === "Escape") onKeep();
      }}
    >
      <fieldset disabled={disabled} className="flex min-w-0 flex-wrap items-end gap-2">
        <label className="min-w-0 flex-1 basis-40 text-sm sm:max-w-56">New date
          <input
            type="date"
            autoFocus
            min={min}
            max={max}
            value={newDate}
            aria-label={`New date for ${longDate}`}
            aria-describedby={refusal ? refusalId : undefined}
            className="w-full rounded-lg border border-border bg-background px-3 py-2 text-sm text-foreground"
            onChange={(event) => {
              setNewDate(event.target.value);
              setRefusal(undefined);
            }}
          />
        </label>
        <EventHubGhostButton type="submit">Move date</EventHubGhostButton>
        <EventHubGhostButton onClick={onKeep}>Keep date</EventHubGhostButton>
      </fieldset>
      {refusal && (
        <p key={refusal.count} id={refusalId} role="alert" ref={showMessage} className="mt-2 scroll-mb-32 text-sm text-danger">
          {refusal.text}
        </p>
      )}
    </form>
  );
}
