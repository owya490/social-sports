"use client";

interface TicketCountSelectProps {
  label: string;
  value: number;
  options: number[];
  onChange: (value: number) => void;
}

export default function TicketCountSelect({ label, value, options, onChange }: TicketCountSelectProps) {
  return (
    <select
      aria-label={label}
      value={value}
      onChange={(event) => onChange(Number(event.target.value))}
      className="h-11 min-w-0 rounded-xl border border-border bg-background px-2 text-sm font-medium"
    >
      {options.map((count) => (
        <option key={count} value={count}>
          {count} {count === 1 ? label : label + "s"}
        </option>
      ))}
    </select>
  );
}
