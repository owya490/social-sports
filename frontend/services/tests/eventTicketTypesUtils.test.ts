import { EventTicketTypeId } from "@/interfaces/EventTicketTypeTypes";
import { FormId } from "@/interfaces/FormTypes";
import {
  GENERAL_TICKET_TYPE_NAME,
  buildNewEventInventory,
  reservedSlotLimit,
  resolveEventTicketTypeName,
  resolveFormIdForTicketType,
} from "../src/events/eventsUtils/eventTicketTypesUtils";

const vipTypeId = "vip-type" as EventTicketTypeId;
const gaTypeId = "ga-type" as EventTicketTypeId;
const eventFormId = "event-form" as FormId;
const vipFormId = "vip-form" as FormId;
const gaFormId = "ga-form" as FormId;

const eventWithTypes = {
  formId: eventFormId,
  eventTicketTypes: {
    [gaTypeId]: {
      id: gaTypeId,
      name: GENERAL_TICKET_TYPE_NAME,
      price: 10,
      capacity: 20,
      vacancy: 10,
      formId: gaFormId,
    },
    [vipTypeId]: {
      id: vipTypeId,
      name: "VIP",
      price: 25,
      capacity: 5,
      vacancy: 2,
      formId: vipFormId,
    },
  },
};

it("keeps the ticket ID on a series retry and sends any changes to the form", () => {
  const inventory = buildNewEventInventory(10, 20, null, gaTypeId);
  expect(buildNewEventInventory(10, 20, null, gaTypeId)).toEqual(inventory);
  const changed = buildNewEventInventory(10, 30, null, gaTypeId);
  expect(changed.eventTicketTypes[gaTypeId]).toMatchObject({ id: gaTypeId, capacity: 30, vacancy: 30 });
});

it("limits reservations to the available tickets of one unambiguous type", () => {
  const tickets = eventWithTypes.eventTicketTypes;
  expect(reservedSlotLimit(tickets)).toBe(10);
  expect(reservedSlotLimit({ [vipTypeId]: tickets[vipTypeId] })).toBe(2);
  expect(reservedSlotLimit({ ...tickets, [vipTypeId]: tickets[gaTypeId] })).toBe(0);
  expect(reservedSlotLimit({ [vipTypeId]: tickets[gaTypeId] })).toBe(0);
  for (const value of ["", "  ", "a.b", "a~b", "a*b", "a/b", "a[b", "a]b"]) {
    const id = value as EventTicketTypeId;
    expect(reservedSlotLimit({ [id]: { ...tickets[gaTypeId], id } })).toBe(0);
  }
  expect(reservedSlotLimit({ [gaTypeId]: { ...tickets[gaTypeId], capacity: 2 } })).toBe(0);
  expect(reservedSlotLimit({})).toBe(0);
});

describe("resolveFormIdForTicketType", () => {
  it("uses the ticket type formId instead of the event-level formId", () => {
    expect(resolveFormIdForTicketType(eventWithTypes, vipTypeId)).toBe(vipFormId);
    expect(resolveFormIdForTicketType(eventWithTypes, gaTypeId)).toBe(gaFormId);
  });

  it("does not fall back to event.formId for a non-GA type with no form", () => {
    const event = {
      formId: eventFormId,
      eventTicketTypes: {
        [vipTypeId]: {
          id: vipTypeId,
          name: "VIP",
          price: 25,
          capacity: 5,
          vacancy: 2,
          formId: null,
        },
      },
    };
    expect(resolveFormIdForTicketType(event, vipTypeId)).toBeNull();
  });

  it("falls back to event.formId for General Admission when the type form is unset", () => {
    const event = {
      formId: eventFormId,
      eventTicketTypes: {
        [gaTypeId]: {
          id: gaTypeId,
          name: GENERAL_TICKET_TYPE_NAME,
          price: 10,
          capacity: 20,
          vacancy: 10,
          formId: null,
        },
      },
    };
    expect(resolveFormIdForTicketType(event, gaTypeId)).toBe(eventFormId);
  });
});

describe("resolveEventTicketTypeName", () => {
  it("prefers the name stored on the ticket", () => {
    expect(resolveEventTicketTypeName(eventWithTypes, vipTypeId, "Early Bird VIP")).toBe("Early Bird VIP");
  });

  it("looks up the event ticket type name when the ticket has no stored name", () => {
    expect(resolveEventTicketTypeName(eventWithTypes, vipTypeId)).toBe("VIP");
  });

  it("uses General Admission when the ticket has no type", () => {
    expect(resolveEventTicketTypeName(eventWithTypes, undefined)).toBe(GENERAL_TICKET_TYPE_NAME);
  });
});
