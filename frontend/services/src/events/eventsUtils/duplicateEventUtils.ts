import { EventTicketTypeId, EventTicketTypesMap } from "@/interfaces/EventTicketTypeTypes";
import { EventData, NewEventData } from "@/interfaces/EventTypes";
import { EventPromosMap } from "@/interfaces/PromoTypes";
import {
  createEventTicketType,
  hasEventTicketTypes,
  syncEventAggregatesFromTicketTypes,
} from "./eventTicketTypesUtils";

function cloneTicketTypesForDuplicate(event: EventData): {
  eventTicketTypes: EventTicketTypesMap | undefined;
  idMap: Map<EventTicketTypeId, EventTicketTypeId>;
} {
  const idMap = new Map<EventTicketTypeId, EventTicketTypeId>();
  if (!hasEventTicketTypes(event) || event.eventTicketTypes == null) {
    return { eventTicketTypes: event.eventTicketTypes, idMap };
  }
  const cloned: EventTicketTypesMap = {};
  for (const [originalKey, ticketType] of Object.entries(event.eventTicketTypes)) {
    if (!ticketType) continue;
    const next = createEventTicketType({
      name: ticketType.name,
      price: ticketType.price,
      capacity: ticketType.capacity,
      vacancy: ticketType.capacity,
      formId: ticketType.formId ?? null,
    });
    cloned[next.id] = next;
    idMap.set(originalKey as EventTicketTypeId, next.id);
    if (ticketType.id) {
      idMap.set(ticketType.id, next.id);
    }
  }
  return { eventTicketTypes: cloned, idMap };
}

function remapEventPromosForDuplicate(
  eventPromos: EventPromosMap | undefined,
  idMap: Map<EventTicketTypeId, EventTicketTypeId>
): EventPromosMap | undefined {
  if (!eventPromos) return undefined;
  const remapped: EventPromosMap = {};
  for (const [oldTicketTypeId, promos] of Object.entries(eventPromos)) {
    const newTicketTypeId = idMap.get(oldTicketTypeId as EventTicketTypeId);
    if (newTicketTypeId && promos?.length) {
      remapped[newTicketTypeId] = promos.map((entry) => ({ ...entry }));
    }
  }
  return Object.keys(remapped).length > 0 ? remapped : undefined;
}

type DuplicateEventOverrides = Partial<
  Pick<NewEventData, "name" | "startDate" | "endDate" | "registrationDeadline">
>;

/** Same listing details for createEvent, with a new name, empty attendance, and unsold inventory. */
export function buildDuplicatedNewEventData(event: EventData, overrides: DuplicateEventOverrides = {}): NewEventData {
  const {
    eventId: _eventId,
    organiser: _organiser,
    recurrenceTemplateId: _recurrenceTemplateId,
    recurrenceDate: _recurrenceDate,
    nameTokens: _nameTokens,
    locationTokens: _locationTokens,
    eventPromos: _eventPromos,
    ...rest
  } = event;
  const { eventTicketTypes, idMap } = cloneTicketTypesForDuplicate(event);
  const eventPromos = remapEventPromosForDuplicate(event.eventPromos, idMap);
  const inventory = hasEventTicketTypes({ eventTicketTypes })
    ? syncEventAggregatesFromTicketTypes(eventTicketTypes as EventTicketTypesMap)
    : { price: event.price, capacity: event.capacity, vacancy: event.capacity };

  const { name: overrideName, ...scheduleOverrides } = overrides;

  return {
    ...rest,
    ...scheduleOverrides,
    name: overrideName?.trim() || `Copy of ${event.name.trim() || "event"}`,
    attendees: {},
    attendeesMetadata: {},
    accessCount: 0,
    isActive: true,
    eventTags: [...event.eventTags],
    locationLatLng: { ...event.locationLatLng },
    ...inventory,
    ...(eventTicketTypes ? { eventTicketTypes } : {}),
    ...(eventPromos ? { eventPromos } : {}),
  };
}
