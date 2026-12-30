"use client";

import { EventTicketTypeId, EventTicketTypesMap } from "@/interfaces/EventTicketTypeTypes";
import { EventId } from "@/interfaces/EventTypes";
import { EventPromosMap, PromoId, PromoRecord } from "@/interfaces/PromoTypes";
import { updateEventById } from "@/services/src/events/eventsService";
import { getSortedEventTicketTypes } from "@/services/src/events/eventsUtils/eventTicketTypesUtils";
import { bustOrganiserEventsCache } from "@/services/src/organiser/organiserEventsService";
import { formatPromoSummary } from "@/services/src/promos/promoFormatters";
import { getPromos } from "@/services/src/promos/promosService";
import { PercentBadgeIcon, PlusIcon, TrashIcon } from "@heroicons/react/24/outline";
import { arrayRemove, arrayUnion, FieldValue } from "firebase/firestore";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { AddEventPromoDialog } from "./AddEventPromoDialog";
import { EventHubGhostButton } from "./EventHubStage";

type EventHubPromosEditorProps = {
  eventId: EventId;
  eventTicketTypes: EventTicketTypesMap | undefined;
  eventPromos: EventPromosMap | undefined;
  isActive: boolean;
  saveBlocked?: boolean;
  setEventPromos: (promos: EventPromosMap | undefined) => void;
  onPersistEventPromos?: (nextPromos: EventPromosMap) => Promise<void>;
};

export function EventHubPromosEditor({
  eventId,
  eventTicketTypes,
  eventPromos,
  isActive,
  saveBlocked = false,
  setEventPromos,
  onPersistEventPromos,
}: EventHubPromosEditorProps) {
  const [orgPromos, setOrgPromos] = useState<PromoRecord[]>([]);
  const [loadingPromos, setLoadingPromos] = useState(true);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [dialogOpen, setDialogOpen] = useState(false);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const loadRequestId = useRef(0);

  const sortedTypes = useMemo(() => getSortedEventTicketTypes(eventTicketTypes), [eventTicketTypes]);

  const loadOrgPromos = useCallback(async () => {
    const requestId = ++loadRequestId.current;
    setLoadingPromos(true);
    setLoadError(null);
    try {
      const records = await getPromos();
      if (loadRequestId.current === requestId) {
        setOrgPromos(records);
      }
    } catch (err) {
      if (loadRequestId.current === requestId) {
        setLoadError(err instanceof Error ? err.message : "Could not load promos");
      }
    } finally {
      if (loadRequestId.current === requestId) {
        setLoadingPromos(false);
      }
    }
  }, []);

  useEffect(() => {
    const requestRef = loadRequestId;
    const requestId = ++requestRef.current;
    getPromos()
      .then((records) => {
        if (requestRef.current === requestId) {
          setOrgPromos(records);
          setLoadError(null);
        }
      })
      .catch((err) => {
        if (requestRef.current === requestId) {
          setLoadError(err instanceof Error ? err.message : "Could not load promos");
        }
      })
      .finally(() => {
        if (requestRef.current === requestId) {
          setLoadingPromos(false);
        }
      });
    return () => {
      requestRef.current += 1;
    };
  }, []);

  // Refetch when the organiser returns from the Promotions tab so new promos appear right away.
  useEffect(() => {
    if (!dialogOpen) return;
    const handleFocus = () => {
      void loadOrgPromos();
    };
    window.addEventListener("focus", handleFocus);
    return () => {
      window.removeEventListener("focus", handleFocus);
    };
  }, [dialogOpen, loadOrgPromos]);

  const promoById = useMemo(
    () => new Map(orgPromos.map((record) => [record.promo.promoId, record])),
    [orgPromos]
  );

  const attachedRows = useMemo(() => {
    const rows: { ticketTypeId: EventTicketTypeId; ticketTypeName: string; promoId: PromoId }[] = [];
    for (const { eventTicketTypeId, eventTicketType } of sortedTypes) {
      const entries = eventPromos?.[eventTicketTypeId] ?? [];
      for (const entry of entries) {
        if (entry?.promoId) {
          rows.push({
            ticketTypeId: eventTicketTypeId,
            ticketTypeName: eventTicketType.name,
            promoId: entry.promoId,
          });
        }
      }
    }
    return rows;
  }, [sortedTypes, eventPromos]);

  const persistPromos = async (nextPromos: EventPromosMap, ticketTypeId: EventTicketTypeId, change: FieldValue) => {
    setSaving(true);
    try {
      if (onPersistEventPromos) {
        await onPersistEventPromos(nextPromos);
      } else {
        // The whole map from an old tab would undo the changes of another tab.
        await updateEventById(eventId, { [`eventPromos.${ticketTypeId}`]: change });
        bustOrganiserEventsCache();
      }
      setEventPromos(nextPromos);
    } finally {
      setSaving(false);
    }
  };

  const openAddDialog = () => {
    setError(null);
    setDialogOpen(true);
    void loadOrgPromos();
  };

  const handleAdd = async (ticketTypeId: EventTicketTypeId, promoId: PromoId) => {
    const currentList = eventPromos?.[ticketTypeId] ?? [];
    if (currentList.some((entry) => entry.promoId === promoId)) {
      return;
    }
    const nextPromos: EventPromosMap = {
      ...(eventPromos ?? {}),
      [ticketTypeId]: [...currentList, { promoId }],
    };
    await persistPromos(nextPromos, ticketTypeId, arrayUnion({ promoId }));
  };

  const handleRemove = async (ticketTypeId: EventTicketTypeId, promoId: PromoId) => {
    const currentList = eventPromos?.[ticketTypeId] ?? [];
    const nextList = currentList.filter((entry) => entry.promoId !== promoId);
    const nextPromos: EventPromosMap = { ...(eventPromos ?? {}) };
    if (nextList.length === 0) {
      delete nextPromos[ticketTypeId];
    } else {
      nextPromos[ticketTypeId] = nextList;
    }
    setError(null);
    try {
      await persistPromos(nextPromos, ticketTypeId, arrayRemove({ promoId }));
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to remove promo");
    }
  };

  const openPromotionsTab = () => {
    window.open("/organiser/v2/promotions", "_blank", "noopener,noreferrer");
  };

  return (
    <div className="space-y-3 border-t border-border pt-4">
      <div className="flex items-start justify-between gap-3">
        <div className="min-w-0 flex items-start gap-2">
          <PercentBadgeIcon className="h-4 w-4 text-foreground-muted shrink-0 mt-0.5" aria-hidden />
          <div className="min-w-0">
            <p className="text-sm font-semibold text-foreground font-sans">Promos</p>
            <p className="text-xs text-foreground-muted font-sans mt-0.5">
              Attach discounts per ticket type. Manage promos under Promotions.
            </p>
          </div>
        </div>
        {isActive && sortedTypes.length > 0 ? (
          <EventHubGhostButton onClick={openAddDialog} disabled={saving}>
            <PlusIcon className="h-4 w-4" aria-hidden />
            Add
          </EventHubGhostButton>
        ) : null}
      </div>

      {loadError ? (
        <div className="rounded-xl border border-border bg-background px-4 py-3 flex items-center justify-between gap-3">
          <p className="text-sm text-danger font-sans">{loadError}</p>
          <EventHubGhostButton onClick={() => void loadOrgPromos()} disabled={loadingPromos}>
            Retry
          </EventHubGhostButton>
        </div>
      ) : null}

      {attachedRows.length === 0 ? (
        <div className="rounded-xl border border-border bg-background px-4 py-3">
          <p className="text-sm text-foreground-muted font-sans">No promos attached.</p>
        </div>
      ) : (
        <ul className="space-y-2">
          {attachedRows.map(({ ticketTypeId, ticketTypeName, promoId }) => {
            const record = promoById.get(promoId);
            const title = record
              ? record.promo.name
              : loadingPromos
                ? "Loading promo..."
                : loadError
                  ? "Promo unavailable"
                  : "Removed promo";
            return (
              <li
                key={`${ticketTypeId}-${promoId}`}
                className="rounded-xl border border-border bg-background px-3 py-3 flex items-center justify-between gap-3"
              >
                <div className="min-w-0 flex items-start gap-2.5">
                  <PercentBadgeIcon className="h-4 w-4 text-foreground-muted shrink-0 mt-0.5" aria-hidden />
                  <div className="min-w-0">
                    <p className="text-sm font-semibold text-foreground font-sans truncate">{title}</p>
                    <p className="text-xs text-foreground-muted font-sans mt-0.5">
                      {ticketTypeName}
                      {record ? ` · ${formatPromoSummary(record.promo)}` : ""}
                      {record && !record.isActive ? " · Inactive" : ""}
                    </p>
                  </div>
                </div>
                {isActive ? (
                  <EventHubGhostButton
                    onClick={() => void handleRemove(ticketTypeId, promoId)}
                    disabled={saving}
                    className="whitespace-nowrap"
                  >
                    <TrashIcon className="h-4 w-4 shrink-0" aria-hidden />
                    Remove
                  </EventHubGhostButton>
                ) : null}
              </li>
            );
          })}
        </ul>
      )}

      {error ? <p className="text-sm text-danger font-sans">{error}</p> : null}

      <AddEventPromoDialog
        open={dialogOpen && (isActive || saveBlocked)}
        saveBlocked={saveBlocked}
        onClose={() => setDialogOpen(false)}
        sortedTypes={sortedTypes}
        orgPromos={orgPromos}
        loadingPromos={loadingPromos}
        loadError={loadError}
        eventPromos={eventPromos}
        onRetryLoad={() => void loadOrgPromos()}
        onAdd={handleAdd}
        onOpenPromotionsTab={openPromotionsTab}
      />
    </div>
  );
}
