"use client";

import { EventHubGhostButton, EventHubPrimaryButton } from "@/components/organiser/v2/event-hub/EventHubStage";
import { OrganiserModalDialog } from "@/components/organiser/v2/shared/OrganiserModalDialog";
import { useEffect, useState } from "react";

export const RECURRING_WALKTHROUGH_SEEN_KEY = "organiser-recurring-walkthrough-seen";

export const RECURRING_WALKTHROUGH_STEPS = [
  {
    title: "Your series calendar",
    body: "The calendar shows the dates of this series, one month at a time. In the list below it, Session means the session exists and Scheduled means not yet.",
  },
  {
    title: "Cancel one date",
    body: "In the list, select \"Cancel date\" to skip a Scheduled date. \"Undo cancel\" brings an upcoming date back.",
  },
  {
    title: "Change the pattern or timing",
    body: "\"Apply pattern\" changes only upcoming dates that have no session yet. \"Create days before\" sets how many days before a date its session is created.",
  },
  {
    title: "Save your changes",
    body: "Changes on this tab wait until you select \"Review changes\" and then \"Save schedule\". If a session is due, saving creates it.",
  },
];

function hasSeen() {
  try {
    return window.localStorage.getItem(RECURRING_WALKTHROUGH_SEEN_KEY) === "1";
  } catch {
    // Without storage the dialog cannot be remembered, so do not show it on each visit.
    return true;
  }
}

function markSeen() {
  try {
    window.localStorage.setItem(RECURRING_WALKTHROUGH_SEEN_KEY, "1");
  } catch {
    // The dialog still closes.
  }
}

export function RecurringWalkthrough() {
  const [open, setOpen] = useState(false);
  const [step, setStep] = useState(0);
  const { title, body } = RECURRING_WALKTHROUGH_STEPS[step];
  const last = step === RECURRING_WALKTHROUGH_STEPS.length - 1;

  useEffect(() => {
    if (!hasSeen()) setOpen(true);
  }, []);

  function close() {
    markSeen();
    setOpen(false);
  }

  return (
    <div className="mb-3 flex justify-end">
      <button
        type="button"
        onClick={() => {
          setStep(0);
          setOpen(true);
        }}
        className="rounded-lg text-sm text-foreground-secondary underline underline-offset-4 hover:text-foreground focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus"
      >
        How it works
      </button>
      <OrganiserModalDialog open={open} onClose={close} title="How recurring events work">
        <div aria-live="polite" className="mt-3 min-h-32 text-sm font-sans">
          <p className="text-xs text-foreground-muted">
            Step {step + 1} of {RECURRING_WALKTHROUGH_STEPS.length}
          </p>
          <h3 className="mt-1 font-sans text-sm font-semibold text-foreground">{title}</h3>
          <p className="mt-1 leading-relaxed text-foreground-secondary">{body}</p>
        </div>
        <div className="mt-4 flex justify-between gap-2">
          <EventHubGhostButton onClick={close}>Skip</EventHubGhostButton>
          <EventHubPrimaryButton onClick={last ? close : () => setStep(step + 1)}>
            {last ? "Done" : "Next"}
          </EventHubPrimaryButton>
        </div>
      </OrganiserModalDialog>
    </div>
  );
}
