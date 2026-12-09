"use client";

import { PromoFormPanel } from "@/components/organiser/v2/promotions/PromoFormPanel";
import { PromotionsHeader } from "@/components/organiser/v2/promotions/PromotionsHeader";
import {
  EntityListEmptyPrimaryAction,
  EntityListEmptyState,
} from "@/components/organiser/v2/shared/EntityListEmptyState";
import { useUser } from "@/components/utility/UserContext";
import { CreatePromoRequest, PromoRecord, PromoType } from "@/interfaces/PromoTypes";
import { formatPromoSummary } from "@/services/src/promos/promoFormatters";
import { createPromo, deletePromo, getPromos, updatePromo } from "@/services/src/promos/promosService";
import { ChevronRightIcon, PercentBadgeIcon } from "@heroicons/react/24/outline";
import { useCallback, useEffect, useLayoutEffect, useState } from "react";
import Skeleton from "react-loading-skeleton";

function promoTypeLabel(type: PromoType): string {
  return type === PromoType.GROUP_DEAL ? "Group deal" : "Early bird";
}

export default function OrganiserPromotionsPage() {
  const { user } = useUser();
  const [promos, setPromos] = useState<PromoRecord[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [panelOpen, setPanelOpen] = useState(false);
  const [editing, setEditing] = useState<PromoRecord | null>(null);

  useLayoutEffect(() => {
    window.scrollTo(0, 0);
  }, []);

  const loadPromos = useCallback(async () => {
    if (!user.userId) return;
    setLoading(true);
    setError(null);
    try {
      setPromos(await getPromos());
    } catch (err) {
      setError(err instanceof Error ? err.message : "Could not load promotions.");
    } finally {
      setLoading(false);
    }
  }, [user.userId]);

  useEffect(() => {
    void loadPromos();
  }, [loadPromos]);

  const openCreate = () => {
    setEditing(null);
    setPanelOpen(true);
  };

  const openEdit = (record: PromoRecord) => {
    setEditing(record);
    setPanelOpen(true);
  };

  const closePanel = () => {
    setPanelOpen(false);
    setEditing(null);
  };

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
    await deletePromo(record.promo.promoId);
    setPromos((prev) => prev.filter((item) => item.promo.promoId !== record.promo.promoId));
  };

  return (
    <div className="min-h-screen bg-surface text-foreground pb-2">
      <PromotionsHeader promoCount={promos.length} loading={loading} onAdd={openCreate} />

      {error ? (
        <div className="px-4 sm:px-6 lg:px-8 max-w-6xl mx-auto mt-6">
          <div className="rounded-xl border border-border bg-background p-6 text-center">
            <p className="text-sm font-semibold text-foreground font-sans">Could not load promotions</p>
            <p className="mt-1 text-xs text-foreground-muted font-sans">{error}</p>
            <button
              type="button"
              onClick={() => void loadPromos()}
              className="mt-4 inline-flex items-center justify-center rounded-xl bg-accent px-4 py-2 text-sm font-semibold text-accent-contrast font-sans hover:brightness-95 transition-[filter] focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus"
            >
              Retry
            </button>
          </div>
        </div>
      ) : loading ? (
        <div className="px-4 sm:px-6 lg:px-8 max-w-6xl mx-auto pb-10">
          <div className="rounded-xl border border-border bg-background overflow-hidden divide-y divide-border">
            {Array.from({ length: 3 }, (_, idx) => (
              <div key={idx} className="p-3.5 sm:p-4 space-y-2">
                <div className="flex justify-between gap-3">
                  <Skeleton height={14} width="35%" />
                  <Skeleton height={18} width={64} />
                </div>
                <Skeleton height={12} width="55%" />
              </div>
            ))}
          </div>
        </div>
      ) : (
        <section aria-label="Promotions" className="px-4 sm:px-6 lg:px-8 max-w-6xl mx-auto pb-10">
          {promos.length === 0 ? (
            <EntityListEmptyState
              variant="empty"
              icon={PercentBadgeIcon}
              title="No promotions yet"
              description="Create a group deal or early bird discount to attach to ticket types."
            >
              <EntityListEmptyPrimaryAction onClick={openCreate}>New promo</EntityListEmptyPrimaryAction>
            </EntityListEmptyState>
          ) : (
            <ul className="rounded-xl border border-border bg-background overflow-hidden divide-y divide-border">
              {promos.map((record) => (
                <li key={record.promo.promoId}>
                  <button
                    type="button"
                    onClick={() => openEdit(record)}
                    className="w-full text-left px-3.5 py-3.5 sm:px-4 sm:py-4 hover:bg-surface-hover transition-colors focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-[-2px] focus-visible:outline-focus"
                    aria-label={`Edit ${record.promo.name}`}
                  >
                    <div className="flex items-start gap-3">
                      <div className="min-w-0 flex-1">
                        <div className="flex flex-wrap items-center gap-2 min-w-0">
                          <p className="min-w-0 text-sm font-semibold text-foreground font-sans truncate leading-snug">
                            {record.promo.name}
                          </p>
                          <span className="shrink-0 rounded-md bg-surface px-1.5 py-0.5 text-xs font-medium text-foreground-secondary font-sans">
                            {promoTypeLabel(record.promo.type)}
                          </span>
                          {!record.isActive ? (
                            <span className="shrink-0 rounded-md bg-surface-muted px-1.5 py-0.5 text-xs font-medium text-foreground-muted font-sans">
                              Inactive
                            </span>
                          ) : null}
                        </div>
                        <p className="mt-1 text-xs text-foreground-muted font-sans">
                          {formatPromoSummary(record.promo)}
                        </p>
                      </div>
                      <ChevronRightIcon className="mt-1 h-4 w-4 shrink-0 text-foreground-muted" aria-hidden />
                    </div>
                  </button>
                </li>
              ))}
            </ul>
          )}
        </section>
      )}

      <PromoFormPanel
        open={panelOpen}
        onClose={closePanel}
        editing={editing}
        onSave={handleSave}
        onDelete={handleDelete}
      />
    </div>
  );
}
