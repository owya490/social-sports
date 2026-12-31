"use client";

import { RecurringEventsForm } from "@/components/events/create/forms/RecurringEventsForm";
import { EventHubPanel } from "@/components/organiser/v2/event-hub/EventHubPanel";
import { NewRecurrenceFormData } from "@/interfaces/RecurringEventTypes";
import { useState } from "react";

type CreateEventRecurrenceModalProps = {
  open: boolean;
  onClose: () => void;
  startDate: string;
  value: NewRecurrenceFormData;
  onSave: (data: NewRecurrenceFormData) => void;
  onCancelEnable: () => void;
};

type BodyProps = {
  startDate: string;
  initial: NewRecurrenceFormData;
  onSave: (data: NewRecurrenceFormData) => void;
  onClose: () => void;
  onCancelEnable: () => void;
  onUnsavedChange: (unsaved: boolean) => void;
  pendingDate: string;
  onPendingDateChange: (date: string) => void;
};

function RecurrencePanelBody({
  startDate,
  initial,
  onSave,
  onClose,
  onCancelEnable,
  onUnsavedChange,
  pendingDate,
  onPendingDateChange,
}: BodyProps) {
  const [draft, setDraft] = useState<NewRecurrenceFormData>(initial);
  const [saveRefused, setSaveRefused] = useState(false);

  // Only chosen dates take real work to make again, so only they ask before the panel closes.
  const changeDraft = (next: NewRecurrenceFormData) => {
    setDraft(next);
    // Set in the same event, so that an immediate Escape also asks.
    onUnsavedChange(next.dates?.join() !== initial.dates?.join());
  };

  const handleClose = () => {
    onCancelEnable();
    onClose();
  };

  const handleSave = () => {
    // A date in the field is not in the series yet, so a save would lose it.
    if (pendingDate) {
      setSaveRefused(true);
      return;
    }
    onSave({ ...draft, recurrenceEnabled: true });
    onClose();
  };

  return (
    <>
      <p className="text-sm text-foreground-muted font-sans mb-4 leading-relaxed">
        Choose how often this event repeats. Each session, including the first, is created the chosen number of days before its
        date. If that day is today or has passed, the session is created immediately.
      </p>
      <RecurringEventsForm
        startDate={startDate}
        newRecurrenceData={draft}
        setRecurrenceData={changeDraft}
        hideEnableSwitch
        onPendingDateChange={onPendingDateChange}
      />
      {/* Always on the page, so that a screen reader announces the message. */}
      <p role="status" className={saveRefused && pendingDate ? "mt-4 text-sm text-danger font-sans" : "sr-only"}>
        {saveRefused && pendingDate && 'Select "Add date", or clear the date.'}
      </p>
      <div className="mt-6 flex items-center justify-end gap-2 border-t border-border pt-4">
        <button
          type="button"
          onClick={handleClose}
          className="rounded-xl border border-border bg-background px-3 py-2 text-sm font-medium text-foreground font-sans hover:bg-surface-hover transition-colors focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-foreground"
        >
          Cancel
        </button>
        <button
          type="button"
          onClick={handleSave}
          className="inline-flex items-center gap-1.5 rounded-xl bg-foreground px-3 py-2 text-sm font-semibold text-background font-sans hover:opacity-90 transition-opacity focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-foreground"
        >
          Save recurrence
        </button>
      </div>
    </>
  );
}

/**
 * Configure recurrence from create. Uses EventHubPanel (right drawer / bottom sheet).
 * Cancel restores the pre-open snapshot (and may clear enable if it was newly toggled).
 */
export function CreateEventRecurrenceModal({
  open,
  onClose,
  startDate,
  value,
  onSave,
  onCancelEnable,
}: CreateEventRecurrenceModalProps) {
  const [unsaved, setUnsaved] = useState(false);
  const [pendingDate, setPendingDate] = useState("");

  const close = () => {
    setUnsaved(false);
    setPendingDate("");
    onClose();
  };

  const handleDismiss = () => {
    onCancelEnable();
    close();
  };

  return (
    <EventHubPanel open={open} onClose={handleDismiss} title="Recurring event" wide hasUnsavedChanges={unsaved || pendingDate !== ""}>
      {open ? (
        <RecurrencePanelBody
          startDate={startDate}
          initial={{ ...value, recurrenceEnabled: true }}
          onSave={onSave}
          onClose={close}
          onCancelEnable={onCancelEnable}
          onUnsavedChange={setUnsaved}
          pendingDate={pendingDate}
          onPendingDateChange={setPendingDate}
        />
      ) : null}
    </EventHubPanel>
  );
}
