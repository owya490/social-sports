"use client";

import { EventHubGhostButton, EventHubPrimaryButton } from "@/components/organiser/v2/event-hub/EventHubStage";
import { EventId } from "@/interfaces/EventTypes";
import { RecurrenceDateKey, RecurrenceDateStatus } from "@/interfaces/RecurringEventTypes";
import { MAX_SCHEDULED_DATES, sessionStartInstant } from "@/services/src/recurringEvents/recurrenceDates";
import { CheckIcon } from "@heroicons/react/24/outline";
import { ReactNode } from "react";
import { SeriesDateActionButton } from "./SeriesDateActionButton";
import {
  diffSeriesSchedule,
  formatSeriesDate,
  formatStartTime,
  newSessionBooking,
  SeriesScheduleDiffInput,
} from "./seriesSchedule";

export type SeriesSaveDiffProps = SeriesScheduleDiffInput & {
  paused: boolean;
  registrationDeadlineBeforeStartMs: number;
  acceptsBookings?: boolean;
  soldOut?: boolean;
  /** The saved setting, to say when this save changes it. */
  recurrenceWasEnabled?: boolean;
  saving?: boolean;
  readOnly?: boolean;
  onConfirm: () => void;
  onBack: () => void;
  onCancelSession?: (date: RecurrenceDateKey, eventId: EventId) => void;
};

function CreatedImmediatelyLabel({ text }: { text: string }) {
  return (
    <span className="inline-flex shrink-0 items-center rounded-full bg-surface-muted px-2 py-0.5 text-xs font-medium text-foreground font-sans">
      {text}
    </span>
  );
}

function DiffSection({ title, count, children }: { title: string; count: number; children: ReactNode }) {
  return (
    <section aria-label={title}>
      <h3 className="mb-1 flex items-baseline justify-between gap-3 text-sm font-semibold text-foreground font-sans">
        {title}
        <span className="text-xs font-normal text-foreground-muted tabular-nums">{count}</span>
      </h3>
      <ul className="divide-y divide-border border-t border-border">{children}</ul>
    </section>
  );
}

export function SeriesSaveDiff({
  paused,
  registrationDeadlineBeforeStartMs,
  acceptsBookings = true,
  soldOut = false,
  recurrenceWasEnabled,
  saving = false,
  readOnly = false,
  onConfirm,
  onBack,
  onCancelSession,
  ...input
}: SeriesSaveDiffProps) {
  const diff = diffSeriesSchedule(input);
  const setting = '"Create new sessions automatically"';
  const settingChanged = recurrenceWasEnabled !== undefined && recurrenceWasEnabled !== input.recurrenceEnabled;
  const settingSubject = settingChanged
    ? `This save turns ${input.recurrenceEnabled ? "on" : "off"} ${setting}.`
    : `${setting} is off.`;
  function creationLabel(date: RecurrenceDateKey) {
    const booking = newSessionBooking({
      startMs: sessionStartInstant(date, input.after.startTime, input.after.timeZone).getTime(),
      deadlineBeforeStartMs: registrationDeadlineBeforeStartMs,
      nowMs: input.now.getTime(),
      paused,
      acceptsBookings,
      soldOut,
      reservedSlots: input.after.reservedSlots,
    });
    if (booking === "closed") return "Created immediately, registration closed";
    if (booking === "paused") return "Created immediately, bookings paused";
    return booking === "open" ? "Opens for booking immediately" : "Created immediately";
  }

  // A new pattern drops a date without a cancellation, so only some removed dates are cancelled.
  const cancelled = diff.removed.filter((date) => input.after.dates[date]?.status === RecurrenceDateStatus.CANCELLED);
  const dropped = diff.removed.filter((date) => !cancelled.includes(date));
  const unchangedDueDates = [...diff.createdImmediately].filter((date) => !diff.added.includes(date)).sort();
  // An ended series creates nothing until it gets a new date.
  const endedWithNoNewDate = !input.seriesActive && diff.added.length === 0;
  const settingEffect = !input.recurrenceEnabled
    ? "Scheduled dates do not become sessions automatically until you turn it on."
    : endedWithNoNewDate ? "" : "Scheduled dates become sessions automatically.";
  const publishedSessions = [...diff.createdCollisions, ...diff.createdOutsidePattern];
  const { createDaysBefore } = input.after;
  const reservedSlotsChanged =
    JSON.stringify(input.before.reservedSlots) !== JSON.stringify(input.after.reservedSlots);

  return (
    <div className="space-y-6">
      <div>
        <h2 className="text-base font-semibold text-foreground font-sans">Review changes</h2>
        <p className="mt-1 text-sm text-foreground-secondary font-sans">
          {diff.hasChanges ? "Check the dates before you save." : "This save does not change any dates."}
        </p>
      </div>

      {diff.tooManyDates ? (
        <p
          role="alert"
          className="rounded-xl border border-border bg-background px-4 py-3 text-sm text-danger font-sans"
        >
          This change would increase the number of scheduled dates to {diff.scheduledCount}, above the limit of{" "}
          {MAX_SCHEDULED_DATES}. Remove dates or choose an earlier end date.
        </p>
      ) : null}

      {settingChanged || !input.recurrenceEnabled ? (
        <p className="rounded-xl border border-border bg-surface px-4 py-3 text-sm text-foreground-secondary font-sans">
          {settingSubject} {settingEffect}
        </p>
      ) : null}

      {reservedSlotsChanged ? (
        <p className="rounded-xl border border-border bg-surface px-4 py-3 text-sm text-foreground-secondary font-sans">
          Reserved slots change for new sessions. Sessions that exist keep theirs.
        </p>
      ) : null}

      {diff.startTimeChanged ? (
        <p className="rounded-xl border border-border bg-surface px-4 py-3 text-sm text-foreground-secondary font-sans">
          Scheduled dates start at {formatStartTime(input.after.startTime)} instead of{" "}
          {formatStartTime(input.before.startTime)}. Sessions that exist keep their time.
        </p>
      ) : null}

      {createDaysBefore !== input.before.createDaysBefore ? (
        <p className="rounded-xl border border-border bg-surface px-4 py-3 text-sm text-foreground-secondary font-sans">
          Sessions are created {createDaysBefore} {createDaysBefore === 1 ? "day" : "days"} before instead of{" "}
          {input.before.createDaysBefore}.
        </p>
      ) : null}

      {input.recurrenceEnabled && endedWithNoNewDate ? (
        <p className="rounded-xl border border-border bg-surface px-4 py-3 text-sm text-foreground-secondary font-sans">
          This series is inactive. Add or restore a date to create sessions again.
        </p>
      ) : null}

      {diff.added.length > 0 ? (
        <DiffSection title="Dates added" count={diff.added.length}>
          {diff.added.map((date) => (
            <li key={date} data-date={date} className="flex flex-wrap items-center justify-between gap-2 py-2.5">
              <span className="text-sm text-foreground font-sans">{formatSeriesDate(date, "long")}</span>
              {diff.createdImmediately.has(date) ? <CreatedImmediatelyLabel text={creationLabel(date)} /> : null}
            </li>
          ))}
        </DiffSection>
      ) : null}

      {[["Dates cancelled", cancelled] as const, ["Dates removed", dropped] as const].map(([title, dates]) =>
        dates.length > 0 ? (
          <DiffSection key={title} title={title} count={dates.length}>
            {dates.map((date) => (
              <li key={date} data-date={date} className="py-2.5 text-sm text-foreground-secondary font-sans line-through">
                {formatSeriesDate(date, "long")}
              </li>
            ))}
          </DiffSection>
        ) : null
      )}

      {unchangedDueDates.length > 0 ? (
        <DiffSection
          title="Also created when you save"
          count={unchangedDueDates.length}
        >
          {unchangedDueDates.map((date) => (
            <li key={date} data-date={date} className="flex flex-wrap items-center justify-between gap-2 py-2.5">
              <span className="text-sm text-foreground font-sans">{formatSeriesDate(date, "long")}</span>
              <CreatedImmediatelyLabel text={creationLabel(date)} />
            </li>
          ))}
        </DiffSection>
      ) : null}

      {publishedSessions.length > 0 ? (
        <DiffSection
          title={diff.createdCollisions.length > 0 ? "Sessions that stay" : "Sessions outside the new pattern"}
          count={publishedSessions.length}
        >
          {publishedSessions.map((session) => (
            <li key={session.date} data-date={session.sessionDate} className="flex flex-wrap items-center justify-between gap-2 py-2.5">
              <span className="text-sm text-foreground font-sans">
                {formatSeriesDate(session.sessionDate, "short")} already has a session, which stays.
                {diff.createdCollisions.includes(session) && (
                  <span role="alert" className="block text-danger">A scheduled session starts at the same time.</span>
                )}
              </span>
              {onCancelSession && <SeriesDateActionButton
                label="Cancel session"
                ariaLabel={`Cancel the session on ${formatSeriesDate(session.sessionDate, "long")}`}
                tone="danger"
                disabled={saving || readOnly}
                onClick={() => onCancelSession(session.date, session.eventId)}
              />}
            </li>
          ))}
        </DiffSection>
      ) : null}

      <div className="flex flex-wrap justify-end gap-2">
        <EventHubGhostButton onClick={onBack} disabled={saving}>
          Back
        </EventHubGhostButton>
        <EventHubPrimaryButton onClick={onConfirm} disabled={saving || readOnly || diff.tooManyDates}>
          <CheckIcon className="h-4 w-4" aria-hidden />
          {saving ? "Saving…" : "Save schedule"}
        </EventHubPrimaryButton>
      </div>
    </div>
  );
}
