"use client";

import { ArrowPathIcon, ClockIcon } from "@heroicons/react/24/outline";

export function SeriesReadOnlyNotice({ onRefresh }: { onRefresh: () => void }) {
  return (
    <div
      role="status"
      className="flex flex-wrap items-start gap-3 rounded-xl border border-border bg-surface px-4 py-3 font-sans"
    >
      <ClockIcon className="mt-0.5 h-4 w-4 shrink-0 text-foreground-secondary" aria-hidden />
      <div className="min-w-0 flex-1">
        <p className="text-sm font-semibold text-foreground">This series is being updated</p>
        <p className="mt-0.5 text-sm text-foreground-secondary">
          You cannot change its dates yet. Refresh the page in a few minutes. If you still see
          this message, contact support.
        </p>
      </div>
      <button
        type="button"
        onClick={onRefresh}
        className="inline-flex min-h-9 shrink-0 items-center gap-1.5 rounded-xl border border-border bg-background px-2.5 text-xs font-medium text-foreground transition-colors hover:bg-surface-hover focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus"
      >
        <ArrowPathIcon className="h-3.5 w-3.5" aria-hidden />
        Refresh page
      </button>
    </div>
  );
}
