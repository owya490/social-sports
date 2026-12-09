"use client";

import { EventHubGhostButton, EventHubPrimaryButton } from "@/components/organiser/v2/event-hub/EventHubStage";
import { OrganiserModalDialog } from "@/components/organiser/v2/shared/OrganiserModalDialog";
import { CreatePromoRequest, PromoAmountType, PromoRecord, PromoType } from "@/interfaces/PromoTypes";
import { centsToDollars, dollarsToCents } from "@/utilities/priceUtils";
import { useEffect, useState } from "react";

interface PromoFormDialogProps {
  open: boolean;
  onClose: () => void;
  editing: PromoRecord | null;
  onSave: (values: CreatePromoRequest) => Promise<void>;
}

function toDatetimeLocal(iso?: string | null): string {
  if (!iso) return "";
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return "";
  const offsetMs = date.getTimezoneOffset() * 60_000;
  return new Date(date.getTime() - offsetMs).toISOString().slice(0, 16);
}

const inputClass =
  "mt-1 w-full rounded-xl border border-border bg-background px-3 py-2 text-sm text-foreground font-sans focus:outline-none focus:ring-2 focus:ring-focus";

export function PromoFormDialog({ open, onClose, editing, onSave }: PromoFormDialogProps) {
  const [name, setName] = useState("");
  const [type, setType] = useState<PromoType>(PromoType.GROUP_DEAL);
  const [amountType, setAmountType] = useState<PromoAmountType>(PromoAmountType.FLAT);
  const [amountInput, setAmountInput] = useState("5");
  const [groupSize, setGroupSize] = useState("2");
  const [endsAt, setEndsAt] = useState("");
  const [isActive, setIsActive] = useState(true);
  const [saving, setSaving] = useState(false);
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

  const amountLabel =
    amountType === PromoAmountType.FLAT
      ? type === PromoType.EARLY_BIRD
        ? "Amount per ticket (AUD)"
        : "Amount per group (AUD)"
      : "Percent (%)";

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!name.trim()) {
      setError("Name is required");
      return;
    }

    const parsedAmount = Number(amountInput);
    const amount =
      amountType === PromoAmountType.FLAT ? dollarsToCents(parsedAmount) : Math.round(parsedAmount);
    if (!Number.isFinite(parsedAmount) || amount <= 0) {
      setError("Discount must be greater than 0");
      return;
    }
    if (amountType === PromoAmountType.PERCENT && amount > 100) {
      setError("Percent discount cannot exceed 100");
      return;
    }

    let parsedGroupSize: number | null = null;
    let parsedEndsAt: string | null = null;
    if (type === PromoType.GROUP_DEAL) {
      const size = parseInt(groupSize, 10);
      if (!Number.isFinite(size) || size < 2) {
        setError("Group size must be at least 2");
        return;
      }
      parsedGroupSize = size;
    } else {
      if (!endsAt) {
        setError("End date is required");
        return;
      }
      const date = new Date(endsAt);
      if (Number.isNaN(date.getTime())) {
        setError("End date is invalid");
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
      setError(err instanceof Error ? err.message : "Failed to save promo");
    } finally {
      setSaving(false);
    }
  };

  return (
    <OrganiserModalDialog open={open} onClose={onClose} title={editing ? "Edit promo" : "New promo"} preventClose={saving}>
      <form onSubmit={(e) => void handleSubmit(e)} className="mt-4 space-y-4">
        <div>
          <label className="block text-xs font-medium text-foreground-secondary font-sans">Name</label>
          <input
            type="text"
            value={name}
            onChange={(e) => setName(e.target.value)}
            placeholder="Bring a friend"
            className={inputClass}
            required
          />
        </div>

        <div>
          <label className="block text-xs font-medium text-foreground-secondary font-sans">Promo type</label>
          <select
            value={type}
            onChange={(e) => setType(e.target.value as PromoType)}
            className={inputClass}
          >
            <option value={PromoType.GROUP_DEAL}>Group deal</option>
            <option value={PromoType.EARLY_BIRD}>Early bird</option>
          </select>
        </div>

        <div className="grid grid-cols-2 gap-3">
          <div>
            <label className="block text-xs font-medium text-foreground-secondary font-sans">Discount type</label>
            <select
              value={amountType}
              onChange={(e) => setAmountType(e.target.value as PromoAmountType)}
              className={inputClass}
            >
              <option value={PromoAmountType.FLAT}>Flat ($)</option>
              <option value={PromoAmountType.PERCENT}>Percent (%)</option>
            </select>
          </div>
          <div>
            <label className="block text-xs font-medium text-foreground-secondary font-sans">{amountLabel}</label>
            <input
              type="number"
              min={amountType === PromoAmountType.FLAT ? 0.01 : 1}
              max={amountType === PromoAmountType.PERCENT ? 100 : undefined}
              step={amountType === PromoAmountType.FLAT ? 0.01 : 1}
              value={amountInput}
              onChange={(e) => setAmountInput(e.target.value)}
              className={inputClass}
              required
            />
          </div>
        </div>

        {type === PromoType.GROUP_DEAL ? (
          <div>
            <label className="block text-xs font-medium text-foreground-secondary font-sans">
              Tickets per group
            </label>
            <input
              type="number"
              min={2}
              step={1}
              value={groupSize}
              onChange={(e) => setGroupSize(e.target.value)}
              className={inputClass}
              required
            />
          </div>
        ) : (
          <div>
            <label className="block text-xs font-medium text-foreground-secondary font-sans">Ends at</label>
            <input
              type="datetime-local"
              value={endsAt}
              onChange={(e) => setEndsAt(e.target.value)}
              className={inputClass}
              required
            />
          </div>
        )}

        {editing ? (
          <label className="flex items-center gap-2 text-sm text-foreground font-sans">
            <input
              type="checkbox"
              checked={isActive}
              onChange={(e) => setIsActive(e.target.checked)}
              className="h-4 w-4 rounded border-border"
            />
            Active
          </label>
        ) : null}

        {error ? <p className="text-sm text-danger font-sans">{error}</p> : null}

        <div className="flex justify-end gap-2 pt-2">
          <EventHubGhostButton onClick={onClose} disabled={saving}>
            Cancel
          </EventHubGhostButton>
          <EventHubPrimaryButton type="submit" disabled={saving}>
            {saving ? "Saving..." : "Save"}
          </EventHubPrimaryButton>
        </div>
      </form>
    </OrganiserModalDialog>
  );
}
