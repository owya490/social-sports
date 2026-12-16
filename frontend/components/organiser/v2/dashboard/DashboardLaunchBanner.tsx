"use client";

import { ArrowRightIcon, XMarkIcon } from "@heroicons/react/24/outline";
import Link from "next/link";
import { useSyncExternalStore } from "react";

const WRAPPED_BANNER_DISMISSED_KEY = "organiser-v2-wrapped-2026-banner-dismissed";
const WRAPPED_BANNER_CHANGE_EVENT = "organiser-v2-wrapped-2026-banner-change";

let dismissedInMemory = false;

function subscribe(callback: () => void): () => void {
  window.addEventListener("storage", callback);
  window.addEventListener(WRAPPED_BANNER_CHANGE_EVENT, callback);
  return () => {
    window.removeEventListener("storage", callback);
    window.removeEventListener(WRAPPED_BANNER_CHANGE_EVENT, callback);
  };
}

function getSnapshot(): boolean {
  if (dismissedInMemory) {
    return true;
  }
  try {
    return localStorage.getItem(WRAPPED_BANNER_DISMISSED_KEY) === "1";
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
      localStorage.setItem(WRAPPED_BANNER_DISMISSED_KEY, "1");
    } catch {
      dismissedInMemory = true;
    }
    window.dispatchEvent(new Event(WRAPPED_BANNER_CHANGE_EVENT));
  };

  return (
    <div className="max-w-6xl mx-auto px-4 sm:px-6 lg:px-8 pt-4 sm:pt-5">
      <div
        role="region"
        aria-label="SPORTSHUB Wrapped 2026"
        className="relative overflow-hidden rounded-xl bg-[#0a40c1] font-sans text-white"
      >
        <Link
          href="/organiser/wrapped/2026"
          className="group flex flex-col items-start gap-3 py-4 pl-4 pr-10 focus-visible:outline focus-visible:outline-2 focus-visible:-outline-offset-4 focus-visible:outline-white sm:flex-row sm:items-center sm:gap-5 sm:py-5 sm:pl-28 sm:pr-12"
        >
          <svg
            aria-hidden="true"
            viewBox="0 0 112 100"
            className="pointer-events-none absolute -right-2 -bottom-2 h-20 sm:bottom-auto sm:-left-2 sm:right-auto sm:h-24"
          >
            <path
              className="hidden sm:block"
              d="M-20 24 77 -10 114 93 17 127Z M-5 68 93 34 M4 89 102 55"
              fill="none"
              stroke="white"
              strokeOpacity=".3"
              strokeWidth="2"
            />
            <g transform="translate(49 50) rotate(-22)">
              <circle r="29" fill="#ffda19" />
              {[0, 120, 240].map((angle) => (
                <path
                  key={angle}
                  transform={`rotate(${angle})`}
                  d="M0 0Q16 -7 14 -25.4A29 29 0 0 1 25.4 -14Q21 8 -8 6Z"
                  fill="#0642bf"
                />
              ))}
            </g>
          </svg>
          <div className="relative">
            <h2 className="text-[clamp(1rem,5vw,1.125rem)] sm:text-base font-black leading-tight tracking-tight md:text-xl">
              SPORTSHUB Wrapped <span className="text-[#e8ff38]">2026</span>
            </h2>
            <p className="mt-1 hidden text-sm leading-snug text-white/90 sm:block">
              See the events you ran, the tickets you sold and who came back.
            </p>
          </div>
          <span className="relative inline-flex shrink-0 items-center gap-2 rounded-full bg-[#e8ff38] px-3 py-2 text-sm font-bold sm:px-4 text-[#091e4b] transition-colors group-hover:bg-white sm:ml-auto">
            View my Wrapped
            <ArrowRightIcon className="h-4 w-4 stroke-2" aria-hidden />
          </span>
        </Link>
        <button
          type="button"
          onClick={handleDismiss}
          aria-label="Dismiss Wrapped announcement"
          className="absolute right-1 top-1 rounded-lg p-2 text-white/80 transition-colors hover:bg-white/10 hover:text-white focus-visible:outline focus-visible:outline-2 focus-visible:outline-white sm:right-2 sm:top-1/2 sm:-translate-y-1/2"
        >
          <XMarkIcon className="h-4 w-4" aria-hidden />
        </button>
      </div>
    </div>
  );
}
