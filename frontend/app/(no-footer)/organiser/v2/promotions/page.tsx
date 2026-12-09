"use client";

import { EventHubGhostButton, EventHubPrimaryButton } from "@/components/organiser/v2/event-hub/EventHubStage";
import { PromoFormDialog } from "@/components/organiser/v2/promotions/PromoFormDialog";
import { useUser } from "@/components/utility/UserContext";
import { CreatePromoRequest, PromoId, PromoRecord } from "@/interfaces/PromoTypes";
import { formatPromoSummary } from "@/services/src/promos/promoFormatters";
import { createPromo, deletePromo, getPromos, updatePromo } from "@/services/src/promos/promosService";
import { PencilIcon, PercentBadgeIcon, PlusIcon, TrashIcon } from "@heroicons/react/24/outline";
import { useCallback, useEffect, useState } from "react";
import Skeleton from "react-loading-skeleton";

export default function OrganiserPromotionsPage() {
  const { user } = useUser();
  const [promos, setPromos] = useState<PromoRecord[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [dialogOpen, setDialogOpen] = useState(false);
  const [editing, setEditing] = useState<PromoRecord | null>(null);
  const [deletingId, setDeletingId] = useState<PromoId | null>(null);

  const loadPromos = useCallback(async () => {
    if (!user.userId) return;
    setLoading(true);
    setError(null);
    try {
      setPromos(await getPromos());
    } catch (err) {
      setError(err instanceof Error ? err.message : "Could not load promos");
    } finally {
      setLoading(false);
    }
  }, [user.userId]);

  useEffect(() => {
    void loadPromos();
  }, [loadPromos]);

  const handleSave = async (values: CreatePromoRequest) => {
    if (editing) {
      const updated = await updatePromo({ ...values, promoId: editing.promo.promoId });
      setPromos((prev) => prev.map((item) => (item.promo.promoId === updated.promo.promoId ? updated : item)));
    } else {
      const created = await createPromo(values);
      setPromos((prev) => [created, ...prev]);
    }
  };

  const handleDelete = async (record: PromoRecord) => {
    if (deletingId) return;
    if (!window.confirm(`Delete promo "${record.promo.name}"?`)) return;
    setDeletingId(record.promo.promoId);
    setError(null);
    try {
      await deletePromo(record.promo.promoId);
      setPromos((prev) => prev.filter((item) => item.promo.promoId !== record.promo.promoId));
    } catch (err) {
      setError(err instanceof Error ? err.message : "Could not delete promo");
    } finally {
      setDeletingId(null);
    }
  };

  return (
    <div className="min-h-screen bg-surface text-foreground pb-10">
      <div className="bg-background border-b border-border">
        <div className="px-4 sm:px-6 lg:px-8 max-w-6xl mx-auto py-5 flex items-center justify-between gap-4">
          <div className="flex items-center gap-2.5">
            <PercentBadgeIcon className="h-5 w-5 text-foreground-muted" aria-hidden />
            <h1 className="text-xl font-semibold text-foreground font-sans">Promotions</h1>
          </div>
          <EventHubPrimaryButton
            onClick={() => {
              setEditing(null);
              setDialogOpen(true);
            }}
          >
            <PlusIcon className="h-4 w-4" aria-hidden />
            New promo
          </EventHubPrimaryButton>
        </div>
      </div>

      <div className="px-4 sm:px-6 lg:px-8 max-w-6xl mx-auto pt-6">
        {error ? (
          <div className="mb-4 rounded-xl border border-border bg-background p-4 flex items-center justify-between gap-3">
            <p className="text-sm text-danger font-sans">{error}</p>
            <EventHubGhostButton onClick={() => void loadPromos()}>Retry</EventHubGhostButton>
          </div>
        ) : null}

        {loading ? (
          <div className="rounded-xl border border-border bg-background overflow-hidden divide-y divide-border">
            {Array.from({ length: 3 }, (_, idx) => (
              <div key={idx} className="p-4 space-y-2">
                <Skeleton height={16} width="35%" />
                <Skeleton height={12} width="55%" />
              </div>
            ))}
          </div>
        ) : promos.length === 0 ? (
          <div className="rounded-xl border border-border bg-background p-8 text-center space-y-3">
            <PercentBadgeIcon className="h-6 w-6 mx-auto text-foreground-muted" aria-hidden />
            <p className="text-sm font-medium text-foreground font-sans">No promotions yet</p>
            <EventHubPrimaryButton
              onClick={() => {
                setEditing(null);
                setDialogOpen(true);
              }}
            >
              <PlusIcon className="h-4 w-4" aria-hidden />
              New promo
            </EventHubPrimaryButton>
          </div>
        ) : (
          <ul className="rounded-xl border border-border bg-background divide-y divide-border">
            {promos.map((record) => {
              const isDeleting = deletingId === record.promo.promoId;
              return (
                <li key={record.promo.promoId} className="p-4 flex items-center justify-between gap-4">
                  <div className="min-w-0 flex items-start gap-3">
                    <PercentBadgeIcon className="h-4 w-4 text-foreground-muted shrink-0 mt-0.5" aria-hidden />
                    <div className="min-w-0">
                      <div className="flex items-center gap-2">
                        <p className="text-sm font-semibold text-foreground font-sans truncate">{record.promo.name}</p>
                        <span
                          className={`rounded-full px-2 py-0.5 text-[11px] font-medium font-sans ${
                            record.isActive
                              ? "bg-surface-muted text-foreground"
                              : "bg-surface-muted text-foreground-muted"
                          }`}
                        >
                          {record.isActive ? "Active" : "Inactive"}
                        </span>
                      </div>
                      <p className="text-xs text-foreground-muted font-sans mt-0.5">
                        {formatPromoSummary(record.promo)}
                      </p>
                    </div>
                  </div>

                  <div className="flex items-center gap-1.5 shrink-0">
                    <EventHubGhostButton
                      onClick={() => {
                        setEditing(record);
                        setDialogOpen(true);
                      }}
                      disabled={isDeleting}
                    >
                      <PencilIcon className="h-4 w-4" aria-hidden />
                      Edit
                    </EventHubGhostButton>
                    <EventHubGhostButton onClick={() => void handleDelete(record)} disabled={deletingId !== null}>
                      <TrashIcon className="h-4 w-4" aria-hidden />
                      {isDeleting ? "Deleting..." : "Delete"}
                    </EventHubGhostButton>
                  </div>
                </li>
              );
            })}
          </ul>
        )}
      </div>

      <PromoFormDialog
        open={dialogOpen}
        onClose={() => {
          setDialogOpen(false);
          setEditing(null);
        }}
        editing={editing}
        onSave={handleSave}
      />
    </div>
  );
}
