"use client";

import { OrganiserModalDialog } from "@/components/organiser/v2/shared/OrganiserModalDialog";
import { EventTicketType, EventTicketTypeId } from "@/interfaces/EventTicketTypeTypes";
import { EventPromosMap, PromoId, PromoRecord } from "@/interfaces/PromoTypes";
import { formatPromoSummary } from "@/services/src/promos/promoFormatters";
import { ArrowTopRightOnSquareIcon } from "@heroicons/react/24/outline";
import { useMemo, useState } from "react";
import { EventHubGhostButton, EventHubPrimaryButton } from "./EventHubStage";

type SortedTicketType = {
  eventTicketTypeId: EventTicketTypeId;
  eventTicketType: EventTicketType;
};

type AddEventPromoDialogProps = {
  open: boolean;
  saveBlocked?: boolean;
  onClose: () => void;
  sortedTypes: SortedTicketType[];
  orgPromos: PromoRecord[];
  loadingPromos: boolean;
  loadError: string | null;
  eventPromos: EventPromosMap | undefined;
  onRetryLoad: () => void;
  onAdd: (ticketTypeId: EventTicketTypeId, promoId: PromoId) => Promise<void>;
  onOpenPromotionsTab: () => void;
};

const selectClass =
  "mt-1 w-full rounded-xl border border-border bg-background px-3 py-2 text-base sm:text-sm text-foreground font-sans focus:outline-none focus:ring-2 focus:ring-focus";

export function AddEventPromoDialog({
  open,
  saveBlocked = false,
  onClose,
  sortedTypes,
  orgPromos,
  loadingPromos,
  loadError,
  eventPromos,
  onRetryLoad,
  onAdd,
  onOpenPromotionsTab,
}: AddEventPromoDialogProps) {
  const [selectedTicketTypeId, setSelectedTicketTypeId] = useState<EventTicketTypeId | "">("");
  const [selectedPromoId, setSelectedPromoId] = useState<PromoId | "">("");
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const handleClose = () => {
    setSelectedTicketTypeId("");
    setSelectedPromoId("");
    setError(null);
    onClose();
  };

  const effectiveTicketTypeId: EventTicketTypeId | "" = sortedTypes.some(
    (item) => item.eventTicketTypeId === selectedTicketTypeId
  )
    ? selectedTicketTypeId
    : (sortedTypes[0]?.eventTicketTypeId ?? "");

  const availablePromos = useMemo(() => {
    if (!effectiveTicketTypeId) return [];
    const existingIds = new Set((eventPromos?.[effectiveTicketTypeId] ?? []).map((entry) => entry.promoId));
    return orgPromos.filter((record) => record.isActive && !existingIds.has(record.promo.promoId));
  }, [orgPromos, eventPromos, effectiveTicketTypeId]);

  const effectivePromoId: PromoId | "" = availablePromos.some((record) => record.promo.promoId === selectedPromoId)
    ? selectedPromoId
    : (availablePromos[0]?.promo.promoId ?? "");

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!effectiveTicketTypeId || !effectivePromoId || saving || saveBlocked) return;
    setSaving(true);
    setError(null);
    try {
      await onAdd(effectiveTicketTypeId, effectivePromoId);
      handleClose();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to save promo");
    } finally {
      setSaving(false);
    }
  };

  return (
    <OrganiserModalDialog open={open} onClose={handleClose} title="Add promo" preventClose={saving}>
      {loadingPromos && orgPromos.length === 0 ? (
        <div className="mt-4 space-y-4">
          <p className="text-sm text-foreground-muted font-sans">Loading promos...</p>
          <div className="flex justify-end">
            <EventHubGhostButton onClick={handleClose}>Close</EventHubGhostButton>
          </div>
        </div>
      ) : loadError && orgPromos.length === 0 ? (
        <div className="mt-4 space-y-4">
          <p className="text-sm text-danger font-sans">{loadError}</p>
          <div className="flex justify-end gap-2">
            <EventHubGhostButton onClick={handleClose}>Close</EventHubGhostButton>
            <EventHubPrimaryButton onClick={onRetryLoad}>Retry</EventHubPrimaryButton>
          </div>
        </div>
      ) : orgPromos.length === 0 ? (
        <div className="mt-4 space-y-4">
          <p className="text-sm text-foreground-secondary font-sans">No promotions created yet.</p>
          <div className="flex justify-end gap-2">
            <EventHubGhostButton onClick={handleClose}>Close</EventHubGhostButton>
            <EventHubPrimaryButton onClick={onOpenPromotionsTab}>
              Create new promo
              <ArrowTopRightOnSquareIcon className="h-4 w-4" aria-hidden />
            </EventHubPrimaryButton>
          </div>
        </div>
      ) : (
        <form onSubmit={(e) => void handleSubmit(e)} className="mt-4 space-y-4">
          <label className="block">
            <span className="block text-xs font-medium text-foreground-secondary font-sans">Ticket type</span>
            <select
              value={effectiveTicketTypeId}
              onChange={(e) => setSelectedTicketTypeId(e.target.value as EventTicketTypeId)}
              className={selectClass}
              disabled={saving}
            >
              {sortedTypes.map(({ eventTicketTypeId, eventTicketType }) => (
                <option key={eventTicketTypeId} value={eventTicketTypeId}>
                  {eventTicketType.name}
                </option>
              ))}
            </select>
          </label>

          {availablePromos.length === 0 ? (
            <p className="text-sm text-foreground-muted font-sans">No remaining active promos for this ticket type.</p>
          ) : (
            <label className="block">
              <span className="block text-xs font-medium text-foreground-secondary font-sans">Promo</span>
              <select
                value={effectivePromoId}
                onChange={(e) => setSelectedPromoId(e.target.value as PromoId)}
                className={selectClass}
                disabled={saving}
              >
                {availablePromos.map((record) => (
                  <option key={record.promo.promoId} value={record.promo.promoId}>
                    {record.promo.name} ({formatPromoSummary(record.promo)})
                  </option>
                ))}
              </select>
            </label>
          )}

          {loadError ? <p className="text-sm text-danger font-sans">{loadError}</p> : null}
          {error ? <p className="text-sm text-danger font-sans">{error}</p> : null}

          <div className="flex items-center justify-between pt-2">
            <button
              type="button"
              onClick={onOpenPromotionsTab}
              className="inline-flex items-center gap-1 text-xs font-medium text-foreground-secondary hover:text-foreground font-sans"
            >
              Create new promo
              <ArrowTopRightOnSquareIcon className="h-3.5 w-3.5" aria-hidden />
            </button>
            <div className="flex gap-2">
              <EventHubGhostButton onClick={handleClose} disabled={saving}>
                Cancel
              </EventHubGhostButton>
              <EventHubPrimaryButton type="submit" disabled={saving || saveBlocked || !effectivePromoId}>
                {saving ? "Adding..." : "Add"}
              </EventHubPrimaryButton>
            </div>
          </div>
        </form>
      )}
    </OrganiserModalDialog>
  );
}
