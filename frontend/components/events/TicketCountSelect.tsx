"use client";

import { MinusIcon, PlusIcon } from "@heroicons/react/24/outline";

interface TicketCountSelectProps {
  label: string;
  value: number;
  options: number[];
  onChange: (value: number) => void;
}

const buttonClass =
  "grid h-11 w-11 place-items-center rounded-full hover:bg-surface-hover disabled:cursor-not-allowed disabled:text-gray-300";

export default function TicketCountSelect({ label, value, options, onChange }: TicketCountSelectProps) {
  // A saved checkout can add a quantity above the remaining vacancy.
  const index = options.indexOf(value);
  const previous = options[index - 1];
  const next = options[index + 1];
  return (
    <div
      role="group"
      aria-label={`${label} quantity`}
      className="flex items-center justify-between rounded-full bg-surface"
    >
      <button
        type="button"
        aria-label={`Remove one ${label.toLowerCase()}`}
        className={buttonClass}
        disabled={previous === undefined}
        onClick={() => onChange(previous)}
      >
        <MinusIcon className="h-4 w-4" />
      </button>
      <output className="min-w-6 text-center text-base font-semibold tabular-nums">
        {value}
        <span className="sr-only"> {value === 1 ? label : label + "s"}</span>
      </output>
      <button
        type="button"
        aria-label={`Add one ${label.toLowerCase()}`}
        className={buttonClass}
        disabled={next === undefined}
        onClick={() => onChange(next)}
      >
        <PlusIcon className="h-4 w-4" />
      </button>
    </div>
  );
}
