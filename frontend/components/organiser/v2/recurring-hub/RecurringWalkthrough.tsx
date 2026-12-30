"use client";

import { EventHubGhostButton, EventHubPrimaryButton } from "@/components/organiser/v2/event-hub/EventHubStage";
import { Dialog, DialogPanel, DialogTitle } from "@headlessui/react";
import { useEffect, useState } from "react";

export const RECURRING_WALKTHROUGH_SEEN_KEY = "organiser-recurring-walkthrough-seen";

const RING = ["outline", "outline-4", "outline-offset-4", "outline-focus", "scroll-mt-20"];
const target = (name: string) => `[data-walkthrough="${name}"]`;

export const RECURRING_WALKTHROUGH_STEPS = [
  {
    title: "Your series calendar",
    targets: [[target("calendar")]],
    body: "The calendar shows the dates of this series, one month at a time. In the list below it, Session means the session exists and Scheduled means not yet.",
  },
  {
    title: "Cancel one date",
    targets: [[`${target("list")} li[data-kind="scheduled"]`, target("list")]],
    body: "In the list, select \"Cancel date\" to skip a Scheduled date. \"Undo cancel\" brings an upcoming date back.",
  },
  {
    title: "Change the pattern or timing",
    targets: [[target("pattern")], [target("timing")]],
    body: "\"Apply pattern\" changes only upcoming dates that have no session yet. \"Create days before\" sets how many days before a date its session is created.",
  },
  {
    title: "Save your changes",
    targets: [[target("review")]],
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

export function highlight(targets: string[][]) {
  const found = targets.flatMap(
    (selectors) => selectors.map((selector) => document.querySelector(selector)).find(Boolean) ?? []
  );
  if (!found.length) return;
  // Room to scroll the last elements of the page to above the step card.
  const padding = document.body.style.paddingBottom;
  document.body.style.paddingBottom = "60vh";
  found.forEach((element) => element.classList.add(...RING));
  const reducedMotion = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
  found[0].scrollIntoView({ block: "start", behavior: reducedMotion ? "instant" : "smooth" });
  return () => {
    found.forEach((element) => element.classList.remove(...RING));
    document.body.style.paddingBottom = padding;
  };
}

export function RecurringWalkthrough() {
  const [open, setOpen] = useState(() => !hasSeen());
  const [step, setStep] = useState(0);
  const { title, body } = RECURRING_WALKTHROUGH_STEPS[step];
  const last = step === RECURRING_WALKTHROUGH_STEPS.length - 1;

  useEffect(() => {
    if (open) return highlight(RECURRING_WALKTHROUGH_STEPS[step].targets);
  }, [open, step]);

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
        <DialogPanel className="fixed inset-x-0 bottom-0 max-h-[50vh] overflow-y-auto rounded-t-2xl border border-border bg-background p-5 shadow-xl sm:inset-x-auto sm:bottom-4 sm:right-4 sm:w-96 sm:rounded-2xl">
          <DialogTitle className="font-sans text-base font-semibold text-foreground">
            How recurring events work
          </DialogTitle>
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
        </DialogPanel>
      </Dialog>
    </div>
  );
}
