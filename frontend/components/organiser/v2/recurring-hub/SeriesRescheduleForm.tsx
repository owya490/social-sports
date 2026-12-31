"use client";

import { EventHubGhostButton } from "@/components/organiser/v2/event-hub/EventHubStage";
import { RecurrenceDateKey } from "@/interfaces/RecurringEventTypes";
import { FormEvent, useEffect, useState } from "react";
import { formatSeriesDate } from "./seriesSchedule";
import { showMessage } from "./viewHelpers";

export function SeriesRescheduleForm({ date, min, max, disabled, onTyped, onMove, onKeep }: {
  date: RecurrenceDateKey;
  min: RecurrenceDateKey;
  max?: RecurrenceDateKey;
  disabled: boolean;
  /** Tells the page what the field holds, so that a typed date is not lost. Must not change between renders. */
  onTyped?: (newDate: string) => void;
  /** Returns the reason when the date cannot change. */
  onMove: (newDate: string) => string | undefined;
  onKeep: () => void;
}) {
  const [newDate, setNewDate] = useState("");
  // The count makes a repeated message a new one, so that a screen reader says it again.
  const [refusal, setRefusal] = useState<{ text: string; count: number }>();
  const longDate = formatSeriesDate(date, "long");
  const refusalId = `series-reschedule-${date}`;
  // A closed field holds no date.
  useEffect(() => () => onTyped?.(""), [onTyped]);

  function submit(event: FormEvent) {
    event.preventDefault();
    const text = onMove(newDate);
    if (text !== undefined) setRefusal((current) => ({ text, count: (current?.count ?? 0) + 1 }));
  }

  return (
    <form
      noValidate
      aria-label={`Change date for ${longDate}`}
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
              onTyped?.(event.target.value);
            }}
          />
        </label>
        <EventHubGhostButton type="submit">Change date</EventHubGhostButton>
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
