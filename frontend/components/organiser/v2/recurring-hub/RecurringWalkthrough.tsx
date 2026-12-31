"use client";

import { EventHubGhostButton, EventHubPrimaryButton } from "@/components/organiser/v2/event-hub/EventHubStage";
import { Dialog, DialogPanel, DialogTitle } from "@headlessui/react";
import { useEffect, useState } from "react";

const SEEN_KEY = "organiser-recurring-walkthrough-seen";

const RING = ["outline", "outline-4", "outline-offset-4", "outline-foreground", "scroll-mt-20"];

// Each target is a data-tour value in the Recurrence tab.
export const RECURRING_WALKTHROUGH_STEPS = [
  {
    title: "Your series calendar",
    target: "series-calendar",
    body: "The calendar shows the dates of this series, one month at a time. In the list below it, Session means the session exists and Scheduled means not yet. To add one extra date, use \"Add date\".",
  },
  {
    title: "Cancel or change one date",
    target: "series-dates",
    body: "In the list, select \"Cancel date\" to skip a Scheduled date, or \"Undo cancel\" to bring it back. To put it on another day, select \"Change date\". If a date has a session, select \"Open session\". Change its date with \"Edit details\", or select \"Delete event\" in Settings. You cannot undo a delete.",
  },
  {
    title: "Change the pattern",
    target: "series-pattern",
    body: "\"Update dates\" replaces the upcoming Scheduled dates. Dates with a session, cancelled dates and dates that you added stay the same.",
  },
  {
    title: "Choose when sessions are created",
    target: "series-timing",
    body: "\"Create sessions (days before)\" sets how many days before a date its session is created. \"Create session now\" creates one session at once. Clear \"Create new sessions automatically\" to stop new sessions.",
  },
  {
    title: "Save your changes",
    target: "series-review",
    body: "Schedule edits wait until you select \"Review changes\" and then \"Save schedule\". When \"Create new sessions automatically\" is on, saving also creates the sessions that are due.",
  },
];

function hasSeen() {
  try {
    return window.localStorage.getItem(SEEN_KEY) === "1";
  } catch {
    // Without storage the dialog cannot be remembered, so do not show it on each visit.
    return true;
  }
}

function markSeen() {
  try {
    window.localStorage.setItem(SEEN_KEY, "1");
  } catch {
    // The dialog still closes.
  }
}

function highlight(target: string) {
  const element = document.querySelector(`[data-tour="${target}"]`);
  if (!element) return;
  // Room to scroll the last elements of the page to above the step card.
  const padding = document.body.style.paddingBottom;
  document.body.style.paddingBottom = "60vh";
  element.classList.add(...RING);
  const reducedMotion = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
  element.scrollIntoView({ block: "start", behavior: reducedMotion ? "instant" : "smooth" });
  return () => {
    element.classList.remove(...RING);
    document.body.style.paddingBottom = padding;
  };
}

export function RecurringWalkthrough() {
  const [open, setOpen] = useState(() => !hasSeen());
  const [step, setStep] = useState(0);
  const { title, body, target } = RECURRING_WALKTHROUGH_STEPS[step];
  const last = step === RECURRING_WALKTHROUGH_STEPS.length - 1;

  useEffect(() => {
    if (open) return highlight(target);
  }, [open, target]);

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
      <Dialog open={open} onClose={close} className="relative z-50">
        <div className="fixed inset-0 bg-black/10" aria-hidden="true" />
        <DialogPanel className="fixed inset-x-0 bottom-0 flex max-h-[50vh] flex-col rounded-t-2xl border border-border bg-background p-5 shadow-xl sm:inset-x-auto sm:bottom-4 sm:right-4 sm:w-96 sm:rounded-2xl">
          <DialogTitle className="font-sans text-base font-semibold text-foreground">
            How recurring events work
          </DialogTitle>
          <div aria-live="polite" className="mt-3 flex min-h-0 flex-col text-sm font-sans">
            {/* The key starts each step at its top when the text needs to scroll. */}
            <div key={step} className="overflow-y-auto">
              <p className="text-xs text-foreground-muted">
                Step {step + 1} of {RECURRING_WALKTHROUGH_STEPS.length}
              </p>
              <h3 className="mt-1 font-sans text-sm font-semibold text-foreground">{title}</h3>
              <p className="mt-1 leading-relaxed text-foreground-secondary">{body}</p>
            </div>
          </div>
          <div className="mt-4 flex justify-between gap-2">
            <EventHubGhostButton onClick={close}>Skip</EventHubGhostButton>
            <EventHubPrimaryButton onClick={last ? close : () => setStep(step + 1)}>
              {last ? "Done" : "Next"}
            </EventHubPrimaryButton>
          </div>
        </DialogPanel>
      </Dialog>
    </div>
  );
}
