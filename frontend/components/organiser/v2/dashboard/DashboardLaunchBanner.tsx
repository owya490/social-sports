"use client";

import { ArrowTopRightOnSquareIcon, XMarkIcon } from "@heroicons/react/24/outline";
import { useSyncExternalStore } from "react";

const PROMOTIONS_BANNER_DISMISSED_KEY = "organiser-v2-promotions-launch-banner-dismissed";
const PROMOTIONS_BANNER_CHANGE_EVENT = "organiser-v2-promotions-launch-banner-change";
const PROMOTIONS_DOCS_URL = "https://www.sportshub.net.au/docs/organisers/events/promotions";

let dismissedInMemory = false;

function subscribe(callback: () => void): () => void {
  window.addEventListener("storage", callback);
  window.addEventListener(PROMOTIONS_BANNER_CHANGE_EVENT, callback);
  return () => {
    window.removeEventListener("storage", callback);
    window.removeEventListener(PROMOTIONS_BANNER_CHANGE_EVENT, callback);
  };
}

function getSnapshot(): boolean {
  if (dismissedInMemory) {
    return true;
  }
  try {
    return localStorage.getItem(PROMOTIONS_BANNER_DISMISSED_KEY) === "1";
  } catch {
    return false;
  }
}

function getServerSnapshot(): boolean {
  return true;
}

export function DashboardLaunchBanner() {
  const hidden = useSyncExternalStore(subscribe, getSnapshot, getServerSnapshot);

  if (hidden) {
    return null;
  }

  const handleDismiss = () => {
    try {
      localStorage.setItem(PROMOTIONS_BANNER_DISMISSED_KEY, "1");
    } catch {
      dismissedInMemory = true;
    }
    window.dispatchEvent(new Event(PROMOTIONS_BANNER_CHANGE_EVENT));
  };

  return (
    <div className="max-w-6xl mx-auto px-4 sm:px-6 lg:px-8 pt-4 sm:pt-5">
      <div
        role="region"
        aria-label="Promotions launch announcement"
        className="flex items-start sm:items-center justify-between gap-3 rounded-xl bg-foreground px-3.5 py-2.5 sm:px-4 sm:py-3 text-white"
      >
        <div className="flex flex-wrap items-center gap-x-2.5 gap-y-1 min-w-0 text-xs sm:text-sm font-sans">
          <span className="shrink-0 rounded bg-white/15 px-1.5 py-0.5 font-mono text-[11px] uppercase tracking-wider text-white">
            New
          </span>
          <p className="min-w-0 text-white leading-snug">
            <span className="font-semibold">Promotions are now available.</span>{" "}
            <span className="text-white/75">
              Add group deals and early bird discounts to ticket types.
            </span>
          </p>
          <a
            href={PROMOTIONS_DOCS_URL}
            target="_blank"
            rel="noopener noreferrer"
            className="inline-flex shrink-0 items-center gap-1 font-medium text-white underline underline-offset-4 decoration-white/40 hover:decoration-white transition-colors focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus rounded"
          >
            Read the guide
            <ArrowTopRightOnSquareIcon className="h-3.5 w-3.5 stroke-[1.75]" aria-hidden />
          </a>
        </div>
        <button
          type="button"
          onClick={handleDismiss}
          aria-label="Dismiss promotions announcement"
          className="shrink-0 rounded-lg p-1 -mr-1 text-white/60 hover:bg-white/10 hover:text-white transition-colors focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus"
        >
          <XMarkIcon className="h-4 w-4" aria-hidden />
        </button>
      </div>
    </div>
  );
}
