"use client";

import { EventHubPanel } from "@/components/organiser/v2/event-hub/EventHubPanel";
import { EventHubPreferenceRow } from "@/components/organiser/v2/event-hub/EventHubStage";
import { CreatePromoRequest, PromoAmountType, PromoRecord, PromoType } from "@/interfaces/PromoTypes";
import { centsToDollars, dollarsToCents } from "@/utilities/priceUtils";
import { TrashIcon } from "@heroicons/react/24/outline";
import { FormEvent, useEffect, useState } from "react";

const PROMO_FORM_ID = "organiser-promo-form";

const fieldClass =
  "w-full rounded-lg border border-border bg-background px-3 py-2.5 text-base sm:text-sm text-foreground font-sans placeholder:text-foreground-muted focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus";

const selectClass =
  "w-full rounded-lg border border-border bg-background px-3 py-2.5 text-base sm:text-sm text-foreground font-sans focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus";

const PROMO_TYPE_OPTIONS = [
  { value: PromoType.GROUP_DEAL, label: "Group deal" },
  { value: PromoType.EARLY_BIRD, label: "Early bird" },
] as const;

interface PromoFormPanelProps {
  open: boolean;
  onClose: () => void;
  editing: PromoRecord | null;
  onSave: (values: CreatePromoRequest) => Promise<void>;
  onDelete?: (record: PromoRecord) => Promise<void>;
}

function toDatetimeLocal(iso?: string | null): string {
  if (!iso) return "";
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return "";
  const offsetMs = date.getTimezoneOffset() * 60_000;
  return new Date(date.getTime() - offsetMs).toISOString().slice(0, 16);
}

export function PromoFormPanel({ open, onClose, editing, onSave, onDelete }: PromoFormPanelProps) {
  const [name, setName] = useState("");
  const [type, setType] = useState<PromoType>(PromoType.GROUP_DEAL);
  const [amountType, setAmountType] = useState<PromoAmountType>(PromoAmountType.FLAT);
  const [amountInput, setAmountInput] = useState("5");
  const [groupSize, setGroupSize] = useState("2");
  const [endsAt, setEndsAt] = useState("");
  const [isActive, setIsActive] = useState(true);
  const [saving, setSaving] = useState(false);
  const [deleting, setDeleting] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (!open) return;
    if (editing) {
      const { promo } = editing;
      setName(promo.name);
      setType(promo.type);
      setAmountType(promo.amountType);
      setAmountInput(
        promo.amountType === PromoAmountType.FLAT ? String(centsToDollars(promo.amount)) : String(promo.amount)
      );
      setGroupSize(String(promo.groupSize ?? 2));
      setEndsAt(toDatetimeLocal(promo.endsAt));
      setIsActive(editing.isActive);
    } else {
      setName("");
      setType(PromoType.GROUP_DEAL);
      setAmountType(PromoAmountType.FLAT);
      setAmountInput("5");
      setGroupSize("2");
      setEndsAt("");
      setIsActive(true);
    }
    setError(null);
  }, [open, editing]);

  const busy = saving || deleting;

  const amountLabel =
    amountType === PromoAmountType.FLAT
      ? type === PromoType.EARLY_BIRD
        ? "Amount per ticket (AUD)"
        : "Amount per group (AUD)"
      : "Percent (%)";

  const handleAmountTypeChange = (nextType: PromoAmountType) => {
    setAmountType(nextType);
    if (nextType === PromoAmountType.PERCENT) {
      const parsed = Number(amountInput);
      if (Number.isFinite(parsed) && parsed > 0 && !Number.isInteger(parsed)) {
        setAmountInput(String(Math.min(100, Math.round(parsed))));
      }
    }
  };

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    if (busy) return;
    if (!name.trim()) {
      setError("Name is required.");
      return;
    }

    const parsedAmount = Number(amountInput);
    const amount =
      amountType === PromoAmountType.FLAT ? dollarsToCents(parsedAmount) : Math.round(parsedAmount);
    if (!Number.isFinite(parsedAmount) || amount <= 0) {
      setError("Discount must be greater than 0.");
      return;
    }
    if (amountType === PromoAmountType.PERCENT && amount > 100) {
      setError("Percent discount cannot exceed 100.");
      return;
    }

    let parsedGroupSize: number | null = null;
    let parsedEndsAt: string | null = null;
    if (type === PromoType.GROUP_DEAL) {
      const size = Number(groupSize);
      if (!Number.isInteger(size) || size < 2) {
        setError("Tickets per group must be a whole number of at least 2.");
        return;
      }
      parsedGroupSize = size;
    } else {
      if (!endsAt) {
        setError("End date is required.");
        return;
      }
      const date = new Date(endsAt);
      if (Number.isNaN(date.getTime())) {
        setError("End date is invalid.");
        return;
      }
      parsedEndsAt = date.toISOString();
    }

    setSaving(true);
    setError(null);
    try {
      await onSave({
        name: name.trim(),
        type,
        amountType,
        amount,
        groupSize: parsedGroupSize,
        endsAt: parsedEndsAt,
        ...(editing ? { isActive } : {}),
      });
      onClose();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Could not save promo.");
    } finally {
      setSaving(false);
    }
  };

  const handleDelete = async () => {
    if (!editing || !onDelete || busy) return;
    if (!window.confirm(`Delete promo "${editing.promo.name}"?`)) return;
    setDeleting(true);
    setError(null);
    try {
      await onDelete(editing);
      onClose();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Could not delete promo.");
    } finally {
      setDeleting(false);
    }
  };

  return (
    <EventHubPanel
      open={open}
      onClose={onClose}
      title={editing ? "Edit promo" : "New promo"}
      saving={busy}
      footer={
        <div className="flex flex-wrap items-center gap-2">
          <button
            type="submit"
            form={PROMO_FORM_ID}
            disabled={busy}
            className="inline-flex items-center justify-center rounded-xl bg-accent px-4 py-2.5 text-sm font-semibold text-accent-contrast font-sans hover:brightness-95 transition-[filter] focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus disabled:opacity-60"
          >
            {saving ? "Saving…" : "Save"}
          </button>
          <button
            type="button"
            onClick={onClose}
            disabled={busy}
            className="inline-flex items-center justify-center rounded-xl border border-border bg-background px-4 py-2.5 text-sm font-medium text-foreground font-sans hover:bg-surface-hover transition-colors focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus disabled:opacity-60"
          >
            Cancel
          </button>
          {editing && onDelete ? (
            <button
              type="button"
              onClick={() => void handleDelete()}
              disabled={busy}
              className="ml-auto inline-flex items-center gap-1.5 rounded-xl px-3 py-2.5 text-sm font-medium text-danger font-sans hover:bg-surface-hover transition-colors focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus disabled:opacity-60"
            >
              <TrashIcon className="h-4 w-4" aria-hidden />
              {deleting ? "Deleting…" : "Delete"}
            </button>
          ) : null}
        </div>
      }
    >
      <form id={PROMO_FORM_ID} onSubmit={(e) => void handleSubmit(e)} className="space-y-5">
        {error ? (
          <div
            role="alert"
            className="rounded-xl border border-border bg-surface px-3.5 py-3 text-sm text-danger font-sans"
          >
            {error}
          </div>
        ) : null}

        <label className="block space-y-1.5">
          <span className="text-xs font-medium text-foreground-muted font-sans">Name</span>
          <input
            type="text"
            value={name}
            onChange={(e) => setName(e.target.value)}
            placeholder="Bring a friend"
            className={fieldClass}
            disabled={busy}
            required
          />
        </label>

        <fieldset className="space-y-2" disabled={busy}>
          <legend className="text-xs font-medium text-foreground-muted font-sans">Promo type</legend>
          <div className="grid grid-cols-2 gap-2">
            {PROMO_TYPE_OPTIONS.map((option) => {
              const selected = type === option.value;
              return (
                <button
                  key={option.value}
                  type="button"
                  onClick={() => setType(option.value)}
                  className={`rounded-xl border px-3 py-2.5 text-sm font-medium font-sans transition-colors focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus ${
                    selected
                      ? "border-foreground bg-foreground text-background"
                      : "border-border bg-background text-foreground hover:bg-surface-hover"
                  }`}
                  aria-pressed={selected}
                >
                  {option.label}
                </button>
              );
            })}
          </div>
        </fieldset>

        <div className="grid grid-cols-2 gap-3">
          <label className="block space-y-1.5">
            <span className="text-xs font-medium text-foreground-muted font-sans">Discount type</span>
            <select
              value={amountType}
              onChange={(e) => handleAmountTypeChange(e.target.value as PromoAmountType)}
              className={selectClass}
              disabled={busy}
            >
              <option value={PromoAmountType.FLAT}>Flat ($)</option>
              <option value={PromoAmountType.PERCENT}>Percent (%)</option>
            </select>
          </label>
          <label className="block space-y-1.5">
            <span className="text-xs font-medium text-foreground-muted font-sans">{amountLabel}</span>
            <input
              type="number"
              min={amountType === PromoAmountType.FLAT ? 0.01 : 1}
              max={amountType === PromoAmountType.PERCENT ? 100 : undefined}
              step={amountType === PromoAmountType.FLAT ? 0.01 : 1}
              value={amountInput}
              onChange={(e) => setAmountInput(e.target.value)}
              className={fieldClass}
              disabled={busy}
              required
            />
          </label>
        </div>

        {type === PromoType.GROUP_DEAL ? (
          <label className="block space-y-1.5">
            <span className="text-xs font-medium text-foreground-muted font-sans">Tickets per group</span>
            <input
              type="number"
              min={2}
              step={1}
              value={groupSize}
              onChange={(e) => setGroupSize(e.target.value)}
              className={fieldClass}
              disabled={busy}
              required
            />
          </label>
        ) : (
          <label className="block space-y-1.5">
            <span className="text-xs font-medium text-foreground-muted font-sans">Ends at</span>
            <input
              type="datetime-local"
              value={endsAt}
              onChange={(e) => setEndsAt(e.target.value)}
              className={fieldClass}
              disabled={busy}
              required
            />
          </label>
        )}

        {editing ? (
          <div className="border-t border-border pt-1">
            <EventHubPreferenceRow
              title="Active"
              description="Inactive promos do not apply at checkout."
              checked={isActive}
              disabled={busy}
              onChange={setIsActive}
            />
          </div>
        ) : null}
      </form>
    </EventHubPanel>
  );
}
