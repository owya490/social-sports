"use client";

import { EventTicketTypeId, EventTicketTypesMap } from "@/interfaces/EventTicketTypeTypes";
import { EventId } from "@/interfaces/EventTypes";
import { EventPromosMap, formatPromoSummary, PromoId, PromoRecord } from "@/interfaces/PromoTypes";
import { updateEventById } from "@/services/src/events/eventsService";
import { getSortedEventTicketTypes } from "@/services/src/events/eventsUtils/eventTicketTypesUtils";
import { bustOrganiserEventsCache } from "@/services/src/organiser/organiserEventsService";
import { getPromos } from "@/services/src/promos/promosService";
import { Dialog, DialogPanel, DialogTitle, Transition, TransitionChild } from "@headlessui/react";
import { ArrowTopRightOnSquareIcon, PercentBadgeIcon, PlusIcon, TrashIcon } from "@heroicons/react/24/outline";
import { Fragment, useEffect, useMemo, useState } from "react";
import { EventHubGhostButton, EventHubPrimaryButton } from "./EventHubStage";

type EventHubPromosEditorProps = {
  eventId: EventId;
  eventTicketTypes: EventTicketTypesMap | undefined;
  eventPromos: EventPromosMap | undefined;
  isActive: boolean;
  setEventPromos: (promos: EventPromosMap | undefined) => void;
  onPersistEventPromos?: (nextPromos: EventPromosMap) => Promise<void>;
};

const selectClass =
  "mt-1 w-full rounded-xl border border-border bg-background px-3 py-2 text-sm text-foreground font-sans focus:outline-none focus:ring-2 focus:ring-focus";

export function EventHubPromosEditor({
  eventId,
  eventTicketTypes,
  eventPromos,
  isActive,
  setEventPromos,
  onPersistEventPromos,
}: EventHubPromosEditorProps) {
  const [orgPromos, setOrgPromos] = useState<PromoRecord[]>([]);
  const [loadingPromos, setLoadingPromos] = useState(true);
  const [dialogOpen, setDialogOpen] = useState(false);
  const [selectedTicketTypeId, setSelectedTicketTypeId] = useState<EventTicketTypeId | "">("");
  const [selectedPromoId, setSelectedPromoId] = useState<PromoId | "">("");
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const sortedTypes = useMemo(() => getSortedEventTicketTypes(eventTicketTypes), [eventTicketTypes]);

  useEffect(() => {
    let cancelled = false;
    getPromos()
      .then((records) => {
        if (!cancelled) setOrgPromos(records);
      })
      .catch(() => {
        if (!cancelled) setOrgPromos([]);
      })
      .finally(() => {
        if (!cancelled) setLoadingPromos(false);
      });
    return () => {
      cancelled = true;
    };
  }, []);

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

  const availablePromosForSelectedTicket = useMemo(() => {
    if (!selectedTicketTypeId) return [];
    const existingIds = new Set((eventPromos?.[selectedTicketTypeId] ?? []).map((entry) => entry.promoId));
    return orgPromos.filter((record) => record.isActive && !existingIds.has(record.promo.promoId));
  }, [orgPromos, eventPromos, selectedTicketTypeId]);

  const persistPromos = async (nextPromos: EventPromosMap) => {
    setError(null);
    setSaving(true);
    try {
      if (onPersistEventPromos) {
        await onPersistEventPromos(nextPromos);
      } else {
        await updateEventById(eventId, { eventPromos: nextPromos });
        bustOrganiserEventsCache();
      }
      setEventPromos(nextPromos);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to save promos");
      throw err;
    } finally {
      setSaving(false);
    }
  };

  const openAddDialog = () => {
    const defaultTicketTypeId = sortedTypes[0]?.eventTicketTypeId ?? "";
    setSelectedTicketTypeId(defaultTicketTypeId);
    const existingIds = new Set(
      defaultTicketTypeId ? (eventPromos?.[defaultTicketTypeId] ?? []).map((entry) => entry.promoId) : []
    );
    const firstAvailable = orgPromos.find((record) => record.isActive && !existingIds.has(record.promo.promoId));
    setSelectedPromoId(firstAvailable?.promo.promoId ?? "");
    setError(null);
    setDialogOpen(true);
  };

  const handleTicketTypeChange = (nextTicketTypeId: EventTicketTypeId) => {
    setSelectedTicketTypeId(nextTicketTypeId);
    const existingIds = new Set((eventPromos?.[nextTicketTypeId] ?? []).map((entry) => entry.promoId));
    const firstAvailable = orgPromos.find((record) => record.isActive && !existingIds.has(record.promo.promoId));
    setSelectedPromoId(firstAvailable?.promo.promoId ?? "");
  };

  const handleAdd = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!selectedTicketTypeId || !selectedPromoId) return;
    const currentList = eventPromos?.[selectedTicketTypeId] ?? [];
    if (currentList.some((entry) => entry.promoId === selectedPromoId)) {
      setDialogOpen(false);
      return;
    }
    const nextPromos: EventPromosMap = {
      ...(eventPromos ?? {}),
      [selectedTicketTypeId]: [...currentList, { promoId: selectedPromoId }],
    };
    await persistPromos(nextPromos);
    setDialogOpen(false);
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
    await persistPromos(nextPromos);
  };

  const openPromotionsTab = () => {
    window.open("/organiser/v2/promotions", "_blank", "noopener,noreferrer");
  };

  return (
    <div className="space-y-3 border-t border-border pt-4">
      <div className="flex items-start justify-between gap-3">
        <div className="min-w-0 flex items-start gap-2">
          <PercentBadgeIcon className="h-4 w-4 text-foreground-muted shrink-0 mt-0.5" aria-hidden />
          <p className="text-sm font-semibold text-foreground font-sans">Promos</p>
        </div>
        {isActive && sortedTypes.length > 0 ? (
          <EventHubGhostButton onClick={openAddDialog} disabled={saving || loadingPromos}>
            <PlusIcon className="h-4 w-4" aria-hidden />
            Add
          </EventHubGhostButton>
        ) : null}
      </div>

      {attachedRows.length === 0 ? (
        <div className="rounded-xl border border-border bg-background px-4 py-3">
          <p className="text-sm text-foreground-muted font-sans">No promos attached.</p>
        </div>
      ) : (
        <ul className="space-y-2">
          {attachedRows.map(({ ticketTypeId, ticketTypeName, promoId }) => {
            const record = promoById.get(promoId);
            return (
              <li
                key={`${ticketTypeId}-${promoId}`}
                className="rounded-xl border border-border bg-background px-3 py-3 flex items-center justify-between gap-3"
              >
                <div className="min-w-0 flex items-start gap-2.5">
                  <PercentBadgeIcon className="h-4 w-4 text-foreground-muted shrink-0 mt-0.5" aria-hidden />
                  <div className="min-w-0">
                    <p className="text-sm font-semibold text-foreground font-sans truncate">
                      {record ? record.promo.name : "Removed promo"}
                    </p>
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

      <Transition appear show={dialogOpen} as={Fragment}>
        <Dialog as="div" className="relative z-50" onClose={() => setDialogOpen(false)}>
          <TransitionChild
            as={Fragment}
            enter="ease-out duration-200"
            enterFrom="opacity-0"
            enterTo="opacity-100"
            leave="ease-in duration-150"
            leaveFrom="opacity-100"
            leaveTo="opacity-0"
          >
            <div className="fixed inset-0 bg-black/40" />
          </TransitionChild>
          <div className="fixed inset-0 overflow-y-auto">
            <div className="flex min-h-full items-center justify-center p-4">
              <TransitionChild
                as={Fragment}
                enter="ease-out duration-200"
                enterFrom="opacity-0 scale-95"
                enterTo="opacity-100 scale-100"
                leave="ease-in duration-150"
                leaveFrom="opacity-100 scale-100"
                leaveTo="opacity-0 scale-95"
              >
                <DialogPanel className="w-full max-w-md transform rounded-2xl border border-border bg-background p-6 shadow-xl">
                  <DialogTitle className="text-base font-semibold text-foreground font-sans">Add promo</DialogTitle>

                  {orgPromos.length === 0 ? (
                    <div className="mt-4 space-y-4">
                      <p className="text-sm text-foreground-secondary font-sans">No promotions created yet.</p>
                      <div className="flex justify-end gap-2">
                        <EventHubGhostButton onClick={() => setDialogOpen(false)}>Close</EventHubGhostButton>
                        <EventHubPrimaryButton onClick={openPromotionsTab}>
                          Create new promo
                          <ArrowTopRightOnSquareIcon className="h-4 w-4" aria-hidden />
                        </EventHubPrimaryButton>
                      </div>
                    </div>
                  ) : (
                    <form onSubmit={(e) => void handleAdd(e)} className="mt-4 space-y-4">
                      <div>
                        <label className="block text-xs font-medium text-foreground-secondary font-sans">
                          Ticket type
                        </label>
                        <select
                          value={selectedTicketTypeId}
                          onChange={(e) => handleTicketTypeChange(e.target.value as EventTicketTypeId)}
                          className={selectClass}
                        >
                          {sortedTypes.map(({ eventTicketTypeId, eventTicketType }) => (
                            <option key={eventTicketTypeId} value={eventTicketTypeId}>
                              {eventTicketType.name}
                            </option>
                          ))}
                        </select>
                      </div>

                      {availablePromosForSelectedTicket.length === 0 ? (
                        <p className="text-sm text-foreground-muted font-sans">
                          No remaining active promos for this ticket type.
                        </p>
                      ) : (
                        <div>
                          <label className="block text-xs font-medium text-foreground-secondary font-sans">
                            Promo
                          </label>
                          <select
                            value={selectedPromoId}
                            onChange={(e) => setSelectedPromoId(e.target.value as PromoId)}
                            className={selectClass}
                          >
                            {availablePromosForSelectedTicket.map((record) => (
                              <option key={record.promo.promoId} value={record.promo.promoId}>
                                {record.promo.name} ({formatPromoSummary(record.promo)})
                              </option>
                            ))}
                          </select>
                        </div>
                      )}

                      <div className="flex items-center justify-between pt-2">
                        <button
                          type="button"
                          onClick={openPromotionsTab}
                          className="inline-flex items-center gap-1 text-xs font-medium text-foreground-secondary hover:text-foreground font-sans"
                        >
                          Create new promo
                          <ArrowTopRightOnSquareIcon className="h-3.5 w-3.5" aria-hidden />
                        </button>
                        <div className="flex gap-2">
                          <EventHubGhostButton onClick={() => setDialogOpen(false)} disabled={saving}>
                            Cancel
                          </EventHubGhostButton>
                          <EventHubPrimaryButton
                            type="submit"
                            disabled={saving || !selectedPromoId || availablePromosForSelectedTicket.length === 0}
                          >
                            {saving ? "Adding..." : "Add"}
                          </EventHubPrimaryButton>
                        </div>
                      </div>
                    </form>
                  )}
                </DialogPanel>
              </TransitionChild>
            </div>
          </div>
        </Dialog>
      </Transition>
    </div>
  );
}
