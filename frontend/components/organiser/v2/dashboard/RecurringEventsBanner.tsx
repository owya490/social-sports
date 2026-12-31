"use client";

import { ArrowPathIcon, ArrowRightIcon, XMarkIcon } from "@heroicons/react/24/outline";
import Link from "next/link";
import { useDismissedBanner } from "./useDismissedBanner";

const DISMISSED_KEY = "organiser-v2-recurring-events-2027-banner-dismissed";

// The start of 1 February 2027 in Sydney.
export const RECURRING_EVENTS_BANNER_ENDS = Date.parse("2027-02-01T00:00:00+11:00");

export function RecurringEventsBanner() {
  const [dismissed, dismiss] = useDismissedBanner(DISMISSED_KEY);

  if (dismissed || Date.now() >= RECURRING_EVENTS_BANNER_ENDS) {
    return null;
  }

  return (
    <div className="max-w-6xl mx-auto px-4 sm:px-6 lg:px-8 pt-4 sm:pt-5">
      <div
        role="region"
        aria-label="New in recurring events"
        className="relative rounded-xl border border-border bg-background font-sans"
      >
        <Link
          href="/organiser/v2/event/recurring-events"
          onClick={dismiss}
          className="group flex flex-col items-start gap-3 rounded-xl py-4 pl-4 pr-12 focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus sm:flex-row sm:items-center sm:gap-4"
        >
          <span className="hidden h-10 w-10 shrink-0 items-center justify-center rounded-lg bg-accent text-accent-contrast sm:flex">
            <ArrowPathIcon className="h-5 w-5" aria-hidden />
          </span>
          <div>
            <h2 className="text-base font-semibold leading-tight text-foreground">New: choose your own recurring dates</h2>
            <p className="mt-1 hidden text-sm leading-snug text-foreground-secondary sm:block">
              Add, move or cancel one date in a series, or create a session early.
            </p>
          </div>
          <span className="inline-flex shrink-0 items-center gap-2 text-sm font-semibold text-foreground underline-offset-4 group-hover:underline sm:ml-auto">
            See recurring events
            <ArrowRightIcon className="h-4 w-4 stroke-2" aria-hidden />
          </span>
        </Link>
        <button
          type="button"
          onClick={dismiss}
          aria-label="Dismiss recurring events announcement"
          className="absolute right-1 top-1 rounded-lg p-2 text-foreground-muted transition-colors hover:bg-surface-hover hover:text-foreground focus-visible:outline focus-visible:outline-2 focus-visible:outline-focus sm:right-2 sm:top-1/2 sm:-translate-y-1/2"
        >
          <XMarkIcon className="h-4 w-4" aria-hidden />
        </button>
      </div>
    </div>
  );
}
