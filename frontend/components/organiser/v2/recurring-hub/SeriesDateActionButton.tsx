"use client";

export function SeriesDateActionButton({
  label,
  ariaLabel,
  tone = "default",
  disabled,
  onClick,
}: {
  label: string;
  ariaLabel: string;
  tone?: "default" | "danger";
  disabled?: boolean;
  onClick: () => void;
}) {
  return (
    <button
      type="button"
      aria-label={ariaLabel}
      disabled={disabled}
      onClick={onClick}
      className={`inline-flex min-h-9 shrink-0 items-center rounded-xl border border-border bg-background px-2.5 text-xs font-medium font-sans transition-colors hover:bg-surface-hover focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus ${
        tone === "danger" ? "text-danger" : "text-foreground"
      }`}
    >
      {label}
    </button>
  );
}
