"use client";

import { setLeaveGuard } from "@/components/organiser/leaveGuard";
import { DiscardChangesModal } from "@/components/organiser/v2/event-hub/EventHubPanel";
import { EventHubGhostButton, EventHubPrimaryButton, EventHubStage } from "@/components/organiser/v2/event-hub/EventHubStage";
import { ReservedSlotsForm } from "@/components/events/create/forms/ReservedSlotsForm";
import { EventId } from "@/interfaces/EventTypes";
import {
  Frequency,
  RecurrenceDateKey,
  RecurrenceDateStatus,
  RecurrencePattern,
  RecurrenceTemplate,
} from "@/interfaces/RecurringEventTypes";
import { AuthorizationError } from "@/interfaces/exceptions/AuthorizationError";
import { ConflictError } from "@/interfaces/exceptions/ConflictError";
import { NotFoundError } from "@/interfaces/exceptions/NotFoundError";
import { ValidationError } from "@/interfaces/exceptions/ValidationError";
import {
  addDays,
  addMonthsClamped,
  countScheduledDates,
  dateKeyInTimeZone,
  generatePatternDates,
  MAX_SCHEDULED_DATES,
  sessionStartInstant,
} from "@/services/src/recurringEvents/recurrenceDates";
import { resolveEventInventory } from "@/services/src/events/eventsUtils/eventTicketTypesUtils";
import { UpdateRecurrenceTemplateData } from "@/services/src/recurringEvents/recurringEventsService";
import { useRouter } from "next/navigation";
import { FocusEvent, FormEvent, useEffect, useState } from "react";
import { CreateSessionDialog, CreateSessionPrompt } from "./CreateSessionDialog";
import { SeriesSaveDiff } from "./SeriesSaveDiff";
import { SERIES_DATE_LABELS, SeriesScheduleCalendar } from "./SeriesScheduleCalendar";
import { buildSeriesDateEntries, datesAfterPatternUpdate, formatSeriesDate, formatStartTime, isSameSchedule, newSessionBooking, savedPatternDates, scheduledDateNote, SeriesDateEntry, SeriesSession, sessionStartsAt } from "./seriesSchedule";
import { ignoreSecondClick, showMessage } from "./viewHelpers";

const fieldClass = "w-full rounded-lg border border-border bg-background px-3 py-2 text-sm text-foreground";

function isDateKey(value: string) {
  try {
    addDays(value, 0);
    return true;
  } catch {
    return false;
  }
}

function listDates(dates: string[]) {
  const shown = dates.slice(0, 3).map((date) => formatSeriesDate(date, "long")).join(", ");
  return dates.length > 3 ? `${shown} and ${dates.length - 3} more` : shown;
}

function removedDatesNotice(dates: string[]) {
  if (dates.length === 1) return `"Update dates" removed ${listDates(dates)}. Add it again if you need it.`;
  return `"Update dates" removed ${dates.length} dates: ${listDates(dates)}. Add them again if you need them.`;
}

function keptDatesNotice(dates: string[]) {
  if (dates.length === 1) return `Your extra date stays in the series: ${listDates(dates)}. Use "Cancel date" to remove it.`;
  return `Your ${dates.length} extra dates stay in the series: ${listDates(dates)}. Use "Cancel date" to remove one.`;
}

function leftOutDatesNotice(dates: string[]) {
  if (dates.length === 1) return `${listDates(dates)} stays out of the series, because it was removed before. Use "Add date" to add it.`;
  return `${dates.length} dates stay out of the series, because they were removed before: ${listDates(dates)}. Use "Add date" to add one.`;
}

// The other refusals of a save are written for developers.
const READABLE_REFUSAL = /reserv|scheduled dates above|Cannot schedule a past date/i;

// Review and back remove the focused button. A stable function runs only when a view mounts.
const focusView = (view: HTMLDivElement | null) => view?.focus();

type Props = {
  template: RecurrenceTemplate & { schedule: NonNullable<RecurrenceTemplate["schedule"]> };
  sessions: SeriesSession[];
  sessionStarts: ReadonlyMap<EventId, Date>;
  capacity: number;
  readOnly: boolean;
  onSave: (version: number, changes: UpdateRecurrenceTemplateData) => Promise<void>;
  onCreateSession: (version: number, date: RecurrenceDateKey) => Promise<void>;
  /** The page keeps the month, because a save or a new session remounts this component. */
  month?: string;
  onMonthChange: (month: string) => void;
  onUnsavedChange: (unsaved: boolean) => void;
  /** The date of a new session, until its link has focus. */
  focusDate?: RecurrenceDateKey;
  onDateFocused: () => void;
};

export function RecurringHubRecurrence({ template, sessions, sessionStarts, capacity, readOnly, onSave, onCreateSession, month: shownMonth, onMonthChange: setMonth, onUnsavedChange, focusDate, onDateFocused }: Props) {
  const { schedule, eventData, recurrenceData } = template;
  const now = new Date();
  const today = dateKeyInTimeZone(now, schedule.timeZone);
  const latestNewDate = addMonthsClamped(today, 24);
  const [draft, setDraft] = useState(schedule);
  const [initialPattern] = useState<RecurrencePattern>(schedule.lastPattern ?? {
    frequency: recurrenceData.frequency,
    startDate: today,
    endDate: today,
  });
  const [pattern, setPattern] = useState(initialPattern);
  const [removedDates, setRemovedDates] = useState<string[]>([]);
  const [appliedPattern, setAppliedPattern] = useState<{ dates: string[]; startTime: string }>();
  const [generationOverride, setGenerationOverride] = useState<boolean>();
  const [preview, setPreview] = useState(false);
  const [saving, setSaving] = useState(false);
  const [creatingDate, setCreatingDate] = useState<RecurrenceDateKey>();
  const [createPrompt, setCreatePrompt] = useState<CreateSessionPrompt>();
  const [createPromptOpen, setCreatePromptOpen] = useState(false);
  const [error, setError] = useState("");
  const [newDate, setNewDate] = useState("");
  // The count makes a repeated message a new one, so that a screen reader says it again.
  const [addNote, setAddNote] = useState<{ text: string; refused?: boolean; count: number }>();
  // Dates that the organiser added or restored in this draft.
  const [chosenDates, setChosenDates] = useState<string[]>([]);
  const [leaveHref, setLeaveHref] = useState<string>();
  const router = useRouter();
  const [handleRepeatClick] = useState(ignoreSecondClick);
  // The text in the "Change date" field of a row.
  const [typedMoveDate, setTypedMoveDate] = useState("");
  const [handleMoveDateTyped] = useState(() => (value: string) => {
    setTypedMoveDate(value);
    setError("");
  });
  // A new calendar closes an open field.
  const [discardCount, setDiscardCount] = useState(0);
  const locked = readOnly || saving;
  const disabled = locked || Boolean(creatingDate);
  const sessionDurationMs = eventData.endDate.toMillis() - eventData.startDate.toMillis();
  const deadlineOffset = eventData.startDate.toMillis() - eventData.registrationDeadline.toMillis();
  const soldOut = resolveEventInventory(eventData).vacancy <= 0;
  const nextDate = buildSeriesDateEntries(schedule, sessions, sessionDurationMs, now)
    .filter(({ kind }) => kind === "scheduled" || kind === "created")
    .map((entry) => entry.sessionDate ?? entry.date)
    .filter((date) => date >= today)
    .sort()[0];
  const month = shownMonth ?? (nextDate ?? today).slice(0, 7);
  const scheduledDates = Object.keys(draft.dates).filter((date) => draft.dates[date].status === RecurrenceDateStatus.SCHEDULED);
  const cancelDates = Object.keys(schedule.dates).filter((date) =>
    schedule.dates[date].status === RecurrenceDateStatus.SCHEDULED &&
    draft.dates[date]?.status === RecurrenceDateStatus.CANCELLED
  );
  const restoreDates = scheduledDates.filter((date) => schedule.dates[date]?.status === RecurrenceDateStatus.CANCELLED);
  const extendsInactiveSeries = !eventData.isActive &&
    scheduledDates.some((date) => schedule.dates[date]?.status !== RecurrenceDateStatus.SCHEDULED);
  const recurrenceEnabled = generationOverride ?? (recurrenceData.recurrenceEnabled || extendsInactiveSeries);
  const dirty = !isSameSchedule(schedule, draft) || recurrenceEnabled !== recurrenceData.recurrenceEnabled;
  const appliedFields = draft.lastPattern ?? initialPattern;
  const patternEdited = pattern.frequency !== appliedFields.frequency ||
    pattern.startDate !== appliedFields.startDate || pattern.endDate !== appliedFields.endDate;
  const unsaved = dirty || patternEdited || newDate !== "" || typedMoveDate !== "";
  useEffect(() => onUnsavedChange(unsaved), [unsaved, onUnsavedChange]);

  useEffect(() => {
    // A read-only page offers only Refresh, so there is nothing left to keep.
    if (!unsaved || readOnly) return;
    const handleBeforeUnload = (event: BeforeUnloadEvent) => {
      event.preventDefault();
      event.returnValue = "";
    };
    // Links and menus inside the site do not unload the page.
    const holdMove = (href: string) => {
      // A save that runs cannot be discarded.
      if (saving) return false;
      const url = new URL(href, window.location.href);
      // Another site unloads the page, and a link to this page keeps the draft.
      if (url.origin !== window.location.origin || url.pathname === window.location.pathname) return false;
      setLeaveHref(`${url.pathname}${url.search}${url.hash}`);
      return true;
    };
    // Capture runs before the link moves. A link that must run its own handler asks by itself.
    const handleClick = (event: MouseEvent) => {
      if (event.defaultPrevented || event.button !== 0) return;
      if (event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
      const link = (event.target as Element).closest("a[href]");
      if (!link || link.hasAttribute("download") || link.hasAttribute("data-asks-leave")) return;
      if ((link.getAttribute("target") ?? "_self") !== "_self") return;
      if (holdMove(link.getAttribute("href")!)) event.preventDefault();
    };
    window.addEventListener("beforeunload", handleBeforeUnload);
    document.addEventListener("click", handleClick, true);
    const clearGuard = setLeaveGuard(holdMove);
    return () => {
      window.removeEventListener("beforeunload", handleBeforeUnload);
      document.removeEventListener("click", handleClick, true);
      clearGuard();
    };
  }, [unsaved, readOnly, saving]);

  function discard() {
    setDraft(schedule);
    setPattern(initialPattern);
    setRemovedDates([]);
    setChosenDates([]);
    setAppliedPattern(undefined);
    setGenerationOverride(undefined);
    setNewDate("");
    setTypedMoveDate("");
    setDiscardCount((count) => count + 1);
    setAddNote(undefined);
    setError("");
    setPreview(false);
  }

  const canSchedule = (date: string) => {
    const start = sessionStartInstant(date, draft.startTime, draft.timeZone).getTime();
    return date >= today && start + sessionDurationMs > now.getTime();
  };

  function applyPattern(event: FormEvent) {
    event.preventDefault();
    try {
      if (pattern.endDate < pattern.startDate || pattern.endDate < today) {
        setError("Choose an end date on or after the first date and today.");
        return;
      }
      const dates = generatePatternDates(pattern, { fromDate: today });
      const { dates: nextDates, kept, leftOut, lost } = datesAfterPatternUpdate({
        saved: schedule.dates,
        draft: draft.dates,
        patternDates: dates,
        // The saved pattern, not one that this draft applied before.
        previousDates: savedPatternDates(schedule.lastPattern, today),
        chosen: chosenDates,
        removed: removedDates,
        canSchedule,
        today,
      });
      setDraft({ ...draft, lastPattern: pattern, dates: nextDates });
      setAppliedPattern({ dates, startTime: draft.startTime });
      if (lost.length) announce(removedDatesNotice(lost), true);
      else if (kept.length || leftOut.length) {
        announce([kept.length && keptDatesNotice(kept), leftOut.length && leftOutDatesNotice(leftOut)].filter(Boolean).join(" "));
      } else setAddNote(undefined);
      if (dates[0]) setMonth(dates[0].slice(0, 7));
      setError("");
    } catch {
      setError("Choose a valid date range with fewer dates.");
    }
  }

  function announce(text: string, refused?: boolean) {
    setAddNote((current) => ({ text, refused, count: (current?.count ?? 0) + 1 }));
  }

  function changeDate(date: string, status: RecurrenceDateStatus) {
    // A saved date that "Update dates" removed and the organiser adds again is a hand change too.
    if (status === RecurrenceDateStatus.SCHEDULED && (!draft.dates[date] || schedule.dates[date]?.status !== status)) {
      setChosenDates((current) => [...current, date]);
    }
    if (status === RecurrenceDateStatus.CANCELLED && !schedule.dates[date]) {
      setChosenDates((current) => current.filter((value) => value !== date));
      // A new pattern date leaves the draft when removed, so the next pattern must be told to skip it. A date that
      // was only added by hand leaves no mark.
      if (appliedPattern?.dates.includes(date)) setRemovedDates((current) => [...current, date]);
    }
    setDraft((current) => {
      const dates = { ...current.dates };
      if (status === RecurrenceDateStatus.CANCELLED && !schedule.dates[date]) {
        delete dates[date];
      } else {
        dates[date] = { status, eventId: null };
      }
      return { ...current, dates };
    });
    setAddNote(undefined);
    setError("");
  }

  // A moved date leaves one day and takes another, so the limit does not apply to it.
  function addDateRefusal(date: string, moving = false) {
    if (!isDateKey(date)) return "Choose a valid date.";
    const current = draft.dates[date];
    if (current && current.status !== RecurrenceDateStatus.CANCELLED) return "That date is already in the series.";
    // The server does not restore a deleted session.
    if (current?.eventId) return "The session on that date was deleted, so you cannot add that date again.";
    if (date < today) return "That date is in the past.";
    // A far year is a typing error, and the calendar cannot show the year 9999.
    if (!schedule.dates[date] && date > latestNewDate) {
      return `Choose a date no later than ${formatSeriesDate(latestNewDate, "long")}.`;
    }
    if (!canSchedule(date)) return "The session time on that date has passed.";
    const startMs = sessionStartInstant(date, draft.startTime, draft.timeZone).getTime();
    if (sessionStartsAt(draft.dates, sessionStarts, startMs)) {
      return "A moved session already starts at that time.";
    }
    if (!moving && countScheduledDates(draft.dates) >= MAX_SCHEDULED_DATES) {
      return `A series cannot have more than ${MAX_SCHEDULED_DATES} scheduled dates.`;
    }
  }

  function scheduleDate(date: string) {
    changeDate(date, RecurrenceDateStatus.SCHEDULED);
    // The organiser wants this date again, so the next pattern must not skip it.
    setRemovedDates((current) => current.filter((removed) => removed !== date));
    setMonth(date.slice(0, 7));
  }

  // Returns the reason when the date cannot change.
  function moveDate(from: string, to: string) {
    setError("");
    const refusal = addDateRefusal(to, true);
    if (refusal) return refusal;
    changeDate(from, RecurrenceDateStatus.CANCELLED);
    scheduleDate(to);
    // A move back to a saved date can leave nothing to save for these two days.
    const backToSaved = schedule.dates[from]?.status !== RecurrenceDateStatus.SCHEDULED &&
      schedule.dates[to]?.status === RecurrenceDateStatus.SCHEDULED;
    announce(`Changed the date from ${formatSeriesDate(from, "long")} to ${formatSeriesDate(to, "long")}.` +
      (backToSaved ? "" : " It is not saved yet."));
  }

  function addDate(event: FormEvent) {
    event.preventDefault();
    if (disabled) return;
    setError("");
    const refusal = addDateRefusal(newDate);
    if (refusal) {
      announce(refusal, true);
      return;
    }
    const longDate = formatSeriesDate(newDate, "long");
    const savedStatus = schedule.dates[newDate]?.status;
    scheduleDate(newDate);
    setNewDate("");
    announce(savedStatus === RecurrenceDateStatus.SCHEDULED
      ? `${longDate} is back in the series.`
      : `${savedStatus ? "Restored" : "Added"} ${longDate}. It is not saved yet.`);
  }

  async function save() {
    if (disabled) return;
    setSaving(true);
    setLeaveHref(undefined);
    setError("");
    // The default month can differ after a write, so keep the month that the organiser sees.
    setMonth(month);
    try {
      await onSave(schedule.version, {
        // The server adds a new date only from the full list of scheduled dates.
        scheduledDates: appliedPattern || scheduledDates.some((date) => !schedule.dates[date])
          ? scheduledDates
          : undefined,
        cancelDates,
        restoreDates,
        startTime: draft.startTime === schedule.startTime ? undefined : draft.startTime,
        createDaysBefore: draft.createDaysBefore === schedule.createDaysBefore ? undefined : draft.createDaysBefore,
        pattern: appliedPattern ? draft.lastPattern ?? undefined : undefined,
        recurrenceEnabled,
        reservedSlots: draft.reservedSlots === schedule.reservedSlots ? undefined : draft.reservedSlots,
      });
      setPreview(false);
    } catch (error) {
      if (error instanceof ConflictError) return;
      if (error instanceof ValidationError && READABLE_REFUSAL.test(error.message)) {
        setError(error.message);
        return;
      }
      const refused = error instanceof ValidationError || error instanceof AuthorizationError ||
        error instanceof NotFoundError;
      const reserved = (draft.reservedSlots ?? []).reduce((total, slot) => total + slot.slots, 0);
      // Without a refusal from the server, the changes can be saved.
      setError(
        !refused
          ? 'Could not confirm the save. Select "Save schedule" again. It cannot save twice.'
          : reserved > capacity
            ? "Check the ticket types and available quantities, or reduce the reserved spots."
            : "Could not save the schedule. Try again."
      );
    } finally {
      setSaving(false);
    }
  }

  function rowStatus({ date, kind }: SeriesDateEntry) {
    if (kind === "cancelled" && schedule.dates[date]?.status === RecurrenceDateStatus.SCHEDULED) {
      return "Will be cancelled when you save";
    }
    if (kind !== "scheduled") return SERIES_DATE_LABELS[kind];
    const note = scheduledDateNote({
      date,
      schedule: draft,
      willOpen: recurrenceEnabled && (eventData.isActive || extendsInactiveSeries),
      unsaved: dirty,
      now,
      deadlineBeforeStartMs: deadlineOffset,
      paused: eventData.paused,
      acceptsBookings: eventData.paymentsActive,
      soldOut,
    });
    return [SERIES_DATE_LABELS.scheduled, note].filter(Boolean).join(" · ");
  }

  function bookingNotice(startMs: number) {
    const booking = newSessionBooking({
      startMs,
      deadlineBeforeStartMs: deadlineOffset,
      nowMs: now.getTime(),
      paused: eventData.paused,
      acceptsBookings: eventData.paymentsActive,
      soldOut,
      reservedSlots: schedule.reservedSlots,
    });
    if (booking === "closed") return "Registration for it has closed.";
    if (booking === "paused") return "Bookings are paused.";
    const notice = {
      paymentsOff: "People cannot book it yet.",
      mayBeFull: "",
      open: eventData.isPrivate ? "People with the link can book it at once." : "People can book it at once.",
    }[booking];
    return eventData.isPrivate ? `It is private. ${notice}` : notice;
  }

  function askToCreateSession(date: RecurrenceDateKey) {
    if (disabled || unsaved) return;
    const startMs = sessionStartInstant(date, schedule.startTime, schedule.timeZone).getTime();
    const notices = [
      startMs <= now.getTime() ? "It has already started." : "",
      sessionStartsAt(schedule.dates, sessionStarts, startMs)
        ? "Another session of this series already starts at that time."
        : "",
      bookingNotice(startMs),
    ].filter(Boolean);
    const when = `${formatSeriesDate(date, "long")} at ${formatStartTime(schedule.startTime)}`;
    setCreatePrompt({ date, version: schedule.version, when, notices, openedAt: Date.now() });
    setCreatePromptOpen(true);
  }

  // The text in the dialog can be wrong after the series changes, so the dialog closes.
  const showCreatePrompt = createPromptOpen && !disabled && createPrompt?.version === schedule.version;

  async function createSession({ date, version }: CreateSessionPrompt) {
    setCreatePromptOpen(false);
    if (!showCreatePrompt || unsaved) return;
    setCreatingDate(date);
    setError("");
    setMonth(month);
    try {
      await onCreateSession(version, date);
    } catch (error) {
      // The page already says why it refused a conflicting write.
      if (error instanceof ConflictError) return;
      const rejected = error instanceof ValidationError || error instanceof AuthorizationError ||
        error instanceof NotFoundError;
      // Without a refusal from the server, the session can exist.
      setError(rejected ? error.message : "Could not confirm the new session. Refresh the page to check.");
    } finally {
      setCreatingDate(undefined);
    }
  }

  const validSettings = /^\d{2}:\d{2}/.test(draft.startTime) &&
    Number.isInteger(draft.createDaysBefore) && draft.createDaysBefore >= 0 && draft.createDaysBefore <= 365;

  const showBar = unsaved && !readOnly && !preview;
  useEffect(() => {
    if (!showBar) return;
    // The bar can appear, or grow, on top of the control that made the change.
    const focused = document.activeElement;
    if (focused !== document.body) focused?.scrollIntoView({ block: "nearest" });
  }, [showBar, validSettings]);

  // Browsers do not count a sticky bar when they scroll to keyboard focus.
  function keepAboveBar({ target, currentTarget }: FocusEvent<HTMLElement>) {
    if (!showBar || target === currentTarget || target.closest("[data-unsaved-bar]")) return;
    if (target.matches(":focus-visible")) target.scrollIntoView({ block: "nearest" });
  }

  function review() {
    if (patternEdited) {
      setError('Select "Update dates" or "Reset pattern" before you review.');
      return;
    }
    if (newDate) {
      setError('Select "Add date", or clear the date.');
      return;
    }
    if (typedMoveDate) {
      setError('Select "Change date", or clear the date.');
      return;
    }
    if (appliedPattern && appliedPattern.startTime !== draft.startTime) {
      setError('Select "Update dates" again after you change the start time.');
      return;
    }
    if (scheduledDates.some((date) =>
      schedule.dates[date]?.status !== RecurrenceDateStatus.SCHEDULED && !canSchedule(date)
    )) {
      setError("Remove past dates and sessions that have already ended.");
      return;
    }
    setError("");
    setPreview(true);
  }

  return (
    <EventHubStage className="space-y-6">
      {error && (
        // Sticky, because the buttons that cause the message can be a full screen below it.
        <p role="alert" className="sticky top-20 z-10 rounded-lg border border-border bg-background px-3 py-2 text-sm text-danger">
          {error}
        </p>
      )}
      {preview ? (
        <div key="review" ref={focusView} tabIndex={-1} role="group" aria-label="Review changes" className="outline-none"
          // "Save schedule" can take the place of "Review changes".
          onClickCapture={handleRepeatClick}>
          <SeriesSaveDiff
            before={schedule}
            after={draft}
            patternDates={appliedPattern?.dates}
            sessionStarts={sessionStarts}
            recurrenceEnabled={recurrenceEnabled}
            seriesActive={eventData.isActive}
            sessionDurationMs={sessionDurationMs}
            registrationDeadlineBeforeStartMs={deadlineOffset}
            now={now}
            paused={eventData.paused}
            acceptsBookings={eventData.paymentsActive}
            soldOut={soldOut}
            recurrenceWasEnabled={recurrenceData.recurrenceEnabled}
            saving={saving}
            readOnly={readOnly}
            onBack={() => setPreview(false)}
            onConfirm={() => void save()}
          />
        </div>
      ) : (
        <div key="edit" ref={focusView} tabIndex={-1} role="group" aria-label="Schedule" onFocus={keepAboveBar}
          onClickCapture={handleRepeatClick}
          className={`space-y-6 outline-none ${showBar ? "[&_:is(a,button,input,select,textarea)]:scroll-mb-48" : ""}`}>
          <form onSubmit={applyPattern} data-tour="series-pattern">
            <fieldset disabled={disabled} className="grid gap-3 sm:grid-cols-3">
              <label className="text-sm">Frequency
                <select className={fieldClass} value={pattern.frequency}
                  onChange={(event) => setPattern({ ...pattern, frequency: event.target.value as Frequency })}>
                  <option value={Frequency.WEEKLY}>Weekly</option>
                  <option value={Frequency.FORTNIGHTLY}>Fortnightly</option>
                  <option value={Frequency.MONTHLY}>Monthly</option>
                </select>
              </label>
              <label className="text-sm">First date
                <input type="date" required value={pattern.startDate} className={fieldClass}
                  onChange={(event) => setPattern({ ...pattern, startDate: event.target.value })} />
              </label>
              <label className="text-sm">End date
                <input type="date" required value={pattern.endDate} className={fieldClass}
                  onChange={(event) => setPattern({ ...pattern, endDate: event.target.value })} />
              </label>
              <div className="flex gap-2">
                <EventHubGhostButton type="submit" disabled={!validSettings}>Update dates</EventHubGhostButton>
                {patternEdited && (
                  <EventHubGhostButton onClick={() => {
                    setPattern(appliedFields);
                    setError("");
                  }}>
                    Reset pattern
                  </EventHubGhostButton>
                )}
              </div>
            </fieldset>
          </form>
          <fieldset disabled={disabled} data-tour="series-timing" className="grid gap-3 sm:grid-cols-3">
            <label className="text-sm">Start time
              <input type="time" value={draft.startTime.slice(0, 5)} className={fieldClass}
                onChange={(event) => {
                  if (event.target.value) setDraft({ ...draft, startTime: event.target.value });
                }} />
            </label>
            <label className="text-sm">Create sessions (days before)
              <input type="number" min={0} max={365} className={fieldClass}
                value={Number.isNaN(draft.createDaysBefore) ? "" : draft.createDaysBefore}
                onChange={(event) => setDraft({ ...draft, createDaysBefore: event.target.valueAsNumber })} />
            </label>
            <label className="flex items-center gap-2 text-sm">
              <input type="checkbox" checked={recurrenceEnabled}
                onChange={(event) => setGenerationOverride(event.target.checked)} />
              Create new sessions automatically
            </label>
          </fieldset>
          <SeriesScheduleCalendar
            key={discardCount}
            schedule={draft}
            sessions={sessions}
            month={month}
            sessionDurationMs={sessionDurationMs}
            now={now}
            readOnly={locked}
            creatingDate={creatingDate}
            // A read-only page focuses its banner instead.
            focusDate={readOnly ? undefined : focusDate}
            rowStatus={rowStatus}
            onDateFocused={onDateFocused}
            createBlockedReason={unsaved ? "Save or discard your changes before you create a session now." : undefined}
            onCreateSession={eventData.isActive ? askToCreateSession : undefined}
            onPrevMonth={() => setMonth(addMonthsClamped(`${month}-01`, -1).slice(0, 7))}
            onNextMonth={() => setMonth(addMonthsClamped(`${month}-01`, 1).slice(0, 7))}
            onToday={() => setMonth(today.slice(0, 7))}
            onCancelDate={(date) => changeDate(date, RecurrenceDateStatus.CANCELLED)}
            onUndoCancelDate={(date) => changeDate(date, RecurrenceDateStatus.SCHEDULED)}
            onMoveDate={moveDate}
            latestMoveDate={latestNewDate}
            onMoveDateTyped={handleMoveDateTyped}
          >
            <form noValidate onSubmit={addDate} data-shifts-rows>
              <fieldset disabled={disabled} className="flex items-end gap-2">
                <label className="min-w-0 flex-1 text-sm sm:max-w-56">Extra session date
                  <input type="date" min={today} max={latestNewDate} value={newDate} className={fieldClass}
                    onChange={(event) => {
                      setNewDate(event.target.value);
                      setAddNote(undefined);
                      setError("");
                    }} />
                </label>
                <EventHubGhostButton type="submit">Add date</EventHubGhostButton>
              </fieldset>
              {/* Always on the page, so that a screen reader announces each new message. */}
              <p role="status" className={addNote ? `mt-2 text-sm ${addNote.refused ? "text-danger" : ""}` : "sr-only"}>
                {addNote && (
                  <span key={addNote.count} ref={showMessage} className="block scroll-mb-32">{addNote.text}</span>
                )}
              </p>
            </form>
          </SeriesScheduleCalendar>
          <fieldset disabled={disabled} className="min-w-0 rounded-xl border border-border bg-background p-4">
            <legend className="px-1 text-sm font-semibold">Reserved slots</legend>
            <ReservedSlotsForm
              reservedSlots={draft.reservedSlots ?? []}
              setReservedSlots={(reservedSlots) => setDraft({ ...draft, reservedSlots })}
              maxCapacity={capacity}
            />
          </fieldset>
          {/* In the flow while the walkthrough marks the button, so that its step card does not cover it. */}
          <div data-unsaved-bar={showBar || undefined} data-shifts-rows className={`flex flex-wrap items-center justify-end gap-2 ${showBar
            ? "sticky bottom-[max(0.75rem,env(safe-area-inset-bottom))] z-10 rounded-xl border border-border bg-background p-3 has-[[data-tour].outline]:static"
            : ""}`}>
            {showBar && (
              <>
                <p className="mr-auto text-sm font-semibold">Not saved yet</p>
                <EventHubGhostButton disabled={saving || Boolean(creatingDate)} onClick={discard}>Discard changes</EventHubGhostButton>
              </>
            )}
            <span data-tour="series-review" className="flex">
              <EventHubPrimaryButton disabled={disabled || !unsaved || !validSettings} onClick={review}>
                Review changes
              </EventHubPrimaryButton>
            </span>
            {showBar && !validSettings && (
              <p className="w-full text-sm">Set &quot;Create sessions (days before)&quot; from 0 to 365.</p>
            )}
          </div>
        </div>
      )}
      <CreateSessionDialog
        open={showCreatePrompt}
        prompt={createPrompt}
        onClose={() => setCreatePromptOpen(false)}
        onConfirm={() => void createSession(createPrompt!)}
      />
      <DiscardChangesModal
        isOpen={leaveHref !== undefined}
        onKeepEditing={() => setLeaveHref(undefined)}
        onDiscard={() => {
          discard();
          setLeaveHref(undefined);
          router.push(leaveHref!);
        }}
      />
    </EventHubStage>
  );
}
