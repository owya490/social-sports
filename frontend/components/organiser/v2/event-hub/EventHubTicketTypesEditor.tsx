"use client";

import {
  EventTicketTypeFormDialog,
  EventTicketTypeFormValues,
} from "@/components/organiser/event/settings/EventTicketTypeFormDialog";
import { useUser } from "@/components/utility/UserContext";
import { EventTicketTypeId, EventTicketTypesMap } from "@/interfaces/EventTicketTypeTypes";
import { EventId } from "@/interfaces/EventTypes";
import { Order } from "@/interfaces/OrderTypes";
import { EventPromosMap } from "@/interfaces/PromoTypes";
import { Ticket } from "@/interfaces/TicketTypes";
import { RelatedEventFields, updateEventTicketType } from "@/services/src/events/eventsService";
import { bustOrganiserEventsCache } from "@/services/src/organiser/organiserEventsService";
import {
  applyTicketTypeEdit,
  TicketTypeChanges,
  TicketTypeEdit,
  countSoldTicketsForType,
  createEventTicketTypeId,
  GENERAL_TICKET_TYPE_NAME,
  getSortedEventTicketTypes,
} from "@/services/src/events/eventsUtils/eventTicketTypesUtils";
import { centsToDollars, dollarsToCents, getEventPriceDisplay } from "@/utilities/priceUtils";
import { PencilIcon, PlusIcon, TicketIcon, TrashIcon } from "@heroicons/react/24/outline";
import { useMemo, useState } from "react";
import { EventHubGhostButton, EventHubPrimaryButton } from "./EventHubStage";

type EventHubTicketTypesEditorProps = {
  eventId: EventId;
  eventTicketTypes: EventTicketTypesMap | undefined;
  eventPromos?: EventPromosMap;
  orderTicketsMap: Map<Order, Ticket[]>;
  isActive: boolean;
  setEventTicketTypes: (types: EventTicketTypesMap | undefined) => void;
  setEventPromos?: (promos: EventPromosMap | undefined) => void;
  /** When set (e.g. recurring templates), saves via this instead of updateEventTicketType. */
  onPersistTicketTypes?: (nextTypes: EventTicketTypesMap, nextPromos?: EventPromosMap) => Promise<void>;
  /** Hide form picker when forms are managed elsewhere (e.g. event hub Registration). */
  hideFormSelector?: boolean;
};

export function EventHubTicketTypesEditor({
  eventId,
  eventTicketTypes,
  eventPromos,
  orderTicketsMap,
  isActive,
  setEventTicketTypes,
  setEventPromos,
  onPersistTicketTypes,
  hideFormSelector = true,
}: EventHubTicketTypesEditorProps) {
  const { user } = useUser();
  const [dialogOpen, setDialogOpen] = useState(false);
  const [editingId, setEditingId] = useState<EventTicketTypeId | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);

  const sortedTypes = useMemo(() => getSortedEventTicketTypes(eventTicketTypes), [eventTicketTypes]);
  const canDeleteAnyTicketType = sortedTypes.length > 1;
  const editingType = editingId && eventTicketTypes ? eventTicketTypes[editingId] : undefined;

  const persistTicketType = async (edit: TicketTypeEdit, relatedFields: RelatedEventFields = {}) => {
    setError(null);
    setSaving(true);
    try {
      let savedTypes: EventTicketTypesMap;
      if (onPersistTicketTypes) {
        savedTypes = applyTicketTypeEdit(eventTicketTypes ?? {}, edit);
        await onPersistTicketTypes(savedTypes, relatedFields.eventPromos);
      } else {
        savedTypes = await updateEventTicketType(eventId, edit, relatedFields);
        bustOrganiserEventsCache();
      }

      setEventTicketTypes(savedTypes);
      if (relatedFields.eventPromos) {
        setEventPromos?.(relatedFields.eventPromos);
      }
    } catch (e) {
      setError(e instanceof Error ? e.message : "Failed to save ticket types");
      throw e;
    } finally {
      setSaving(false);
    }
  };

  const handleSave = async (values: EventTicketTypeFormValues) => {
    const price = values.priceDollars <= 0 ? 0 : dollarsToCents(values.priceDollars);
    const { name, capacity } = values;
    const formId = values.formId ?? null;
    const relatedFields: RelatedEventFields = {};
    if (!hideFormSelector && name === GENERAL_TICKET_TYPE_NAME) {
      relatedFields.formId = formId;
    }

    if (editingType) {
      const changes: TicketTypeChanges = { name, price };
      // Omit unchanged capacity so a concurrent capacity edit survives a price or name change.
      if (capacity !== editingType.capacity) changes.capacity = capacity;
      if (!hideFormSelector) changes.formId = formId;

      await persistTicketType({ action: "update", id: editingType.id, changes }, relatedFields);
    } else {
      const id = createEventTicketTypeId();
      const fields = { name, price, capacity, formId };
      await persistTicketType({ action: "add", id, fields }, relatedFields);
    }

    setDialogOpen(false);
    setEditingId(null);
  };

  const handleDelete = async (id: EventTicketTypeId) => {
    if (!eventTicketTypes?.[id]) return;
    if (Object.keys(eventTicketTypes).length <= 1) {
      setError("Events must have at least one ticket type.");
      return;
    }
    const sold = countSoldTicketsForType(orderTicketsMap, id, eventTicketTypes);
    if (sold > 0) {
      setError(
        `Cannot delete "${eventTicketTypes[id].name}" because ${sold} ticket(s) have already been sold.`
      );
      return;
    }
    const confirmed = window.confirm(`Delete ticket type "${eventTicketTypes[id].name}"? This cannot be undone.`);
    if (!confirmed) return;
    const relatedFields: RelatedEventFields = {};
    if (eventPromos && id in eventPromos) {
      const { [id]: _removedPromo, ...remainingPromos } = eventPromos;
      relatedFields.eventPromos = remainingPromos;
    }
    try {
      await persistTicketType({ action: "delete", id }, relatedFields);
    } catch {
      // persistTicketType sets the visible error state.
    }
  };

  const openAdd = () => {
    setEditingId(null);
    setDialogOpen(true);
  };

  return (
    <div className="space-y-3">
      <div className="flex items-start justify-between gap-3">
        <div className="min-w-0 flex items-start gap-2">
          <TicketIcon className="h-4 w-4 text-foreground-muted shrink-0 mt-0.5" aria-hidden />
          <div className="min-w-0">
            <p className="text-sm font-semibold text-foreground font-sans">Ticket types</p>
            <p className="text-xs text-foreground-muted font-sans mt-0.5">
              {hideFormSelector
                ? "Set price and capacity per type. Attach forms under Registration."
                : "Set price, capacity, and forms per type."}
            </p>
          </div>
        </div>
        {sortedTypes.length > 0 && isActive ? (
          <EventHubGhostButton onClick={openAdd} disabled={saving}>
            <PlusIcon className="h-4 w-4" aria-hidden />
            Add
          </EventHubGhostButton>
        ) : null}
      </div>

      {sortedTypes.length === 0 ? (
        <div className="rounded-xl border border-border bg-background px-4 py-4 space-y-3">
          <p className="text-sm text-foreground-secondary font-sans">
            {isActive
              ? "Add a ticket type to set price and capacity for this event."
              : "This event has no ticket types. Price and capacity are set on the event."}
          </p>
          {isActive ? (
            <EventHubPrimaryButton onClick={openAdd} disabled={saving}>
              <PlusIcon className="h-4 w-4" aria-hidden />
              Add ticket type
            </EventHubPrimaryButton>
          ) : null}
        </div>
      ) : (
        <ul className="space-y-2">
          {sortedTypes.map(({ eventTicketTypeId, eventTicketType }) => {
            const sold = countSoldTicketsForType(orderTicketsMap, eventTicketTypeId, eventTicketTypes);
            const canDelete = canDeleteAnyTicketType && sold === 0;
            return (
              <li
                key={eventTicketTypeId}
                className="rounded-xl border border-border bg-background px-3 py-3 flex flex-row items-center justify-between gap-3"
              >
                <div className="min-w-0">
                  <p className="text-sm font-semibold text-foreground font-sans truncate">
                    {eventTicketType.name}
                  </p>
                  <p className="text-xs text-foreground-muted font-sans mt-0.5">
                    {getEventPriceDisplay(eventTicketType.price, true)} · {sold} sold ·{" "}
                    {eventTicketType.vacancy} remaining of {eventTicketType.capacity}
                  </p>
                </div>
                <div className="flex items-center gap-1.5 shrink-0 whitespace-nowrap">
                  {isActive ? (
                    <EventHubGhostButton
                      onClick={() => {
                        setEditingId(eventTicketTypeId);
                        setDialogOpen(true);
                      }}
                      disabled={saving}
                      className="whitespace-nowrap"
                    >
                      <PencilIcon className="h-4 w-4 shrink-0" aria-hidden />
                      Edit
                    </EventHubGhostButton>
                  ) : null}
                  {isActive && canDelete ? (
                    <EventHubGhostButton
                      onClick={() => void handleDelete(eventTicketTypeId)}
                      disabled={saving}
                      className="whitespace-nowrap"
                    >
                      <TrashIcon className="h-4 w-4 shrink-0" aria-hidden />
                      Delete
                    </EventHubGhostButton>
                  ) : null}
                </div>
              </li>
            );
          })}
        </ul>
      )}

      {error ? <p className="text-sm text-danger font-sans">{error}</p> : null}

      <EventTicketTypeFormDialog
        open={dialogOpen && isActive}
        onClose={() => {
          setDialogOpen(false);
          setEditingId(null);
        }}
        title={editingId ? "Edit Ticket Type" : "Add Ticket Type"}
        hideFormSelector={hideFormSelector}
        initialValues={
          editingType
            ? {
                name: editingType.name,
                priceDollars: centsToDollars(editingType.price),
                capacity: editingType.capacity,
                formId: editingType.formId ?? null,
              }
            : {
                name: "",
                priceDollars: 1,
                capacity: 20,
                formId: null,
              }
        }
        user={user}
        onSave={handleSave}
      />
    </div>
  );
}
