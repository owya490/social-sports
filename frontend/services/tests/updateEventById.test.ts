import { EventId } from "@/interfaces/EventTypes";
import { EventTicketTypeId } from "@/interfaces/EventTicketTypeTypes";
import { runTransaction, updateDoc } from "firebase/firestore";
import { updateEventById } from "../src/events/eventsService";

jest.mock("../src/users/usersService", () => ({
  getPublicUserById: jest.fn().mockResolvedValue({ userId: "host" }),
}));
jest.mock("../src/firebase", () => ({ db: {} }));
jest.mock("../src/events/eventsUtils/commonEventsUtils", () => ({
  findEventDocRef: jest.fn().mockResolvedValue("event"),
}));
jest.mock("firebase/firestore", () => ({
  ...jest.requireActual("firebase/firestore"),
  runTransaction: jest.fn(),
  updateDoc: jest.fn(),
}));

const id = "general" as EventTicketTypeId;
const eventId = "event" as EventId;
const ticket = { id, name: "General Admission", capacity: 30, vacancy: 10, price: 500 };
const original = { [id]: ticket };
const update = jest.fn();

beforeEach(() => {
  jest.clearAllMocks();
  const get = jest.fn().mockResolvedValue({
    exists: () => true,
    data: () => ({ organiserId: "host", name: "Social", eventTicketTypes: { [id]: { ...ticket, vacancy: 4 } } }),
  });
  (runTransaction as jest.Mock).mockImplementation((_db, callback) => callback({ get, update }));
});

it("keeps four places after six bookings while the organiser edits the price", async () => {
  const eventTicketTypes = { [id]: { ...ticket, price: 600 } };
  const saved = await updateEventById(eventId, { originalTicketTypes: original, eventTicketTypes });
  expect(saved.eventTicketTypes).toEqual({ [id]: { ...ticket, price: 600, vacancy: 4 } });
  expect(update).toHaveBeenCalledWith("event", { eventTicketTypes: saved.eventTicketTypes });
});

it("adds only the change in capacity to the current vacancy", async () => {
  const eventTicketTypes = { [id]: { ...ticket, capacity: 32 } };
  const saved = await updateEventById(eventId, { originalTicketTypes: original, eventTicketTypes });
  expect(saved.eventTicketTypes?.[id].vacancy).toBe(6);
});

it("rejects capacity below the current booking count", async () => {
  const eventTicketTypes = { [id]: { ...ticket, capacity: 25 } };
  await expect(updateEventById(eventId, { originalTicketTypes: original, eventTicketTypes })).rejects.toThrow("Capacity");
  expect(update).not.toHaveBeenCalled();
});

it("blocks deletion when bookings arrived after the editor opened", async () => {
  const empty = { [id]: { ...ticket, vacancy: 30 } };
  await expect(updateEventById(eventId, { originalTicketTypes: empty, eventTicketTypes: {} })).rejects.toThrow("Cannot delete");
  expect(update).not.toHaveBeenCalled();
});

it("does not undo another organiser's capacity change", async () => {
  const old = { [id]: { ...ticket, capacity: 36 } };
  await expect(updateEventById(eventId, { originalTicketTypes: old, eventTicketTypes: old })).rejects.toThrow("Reload");
  expect(update).not.toHaveBeenCalled();
});

it("keeps current vacancy when removing a registration form", async () => {
  const next = { [id]: { ...ticket, formId: null } };
  const saved = await updateEventById(eventId, { originalTicketTypes: original, eventTicketTypes: next, formId: null });
  expect(saved.eventTicketTypes?.[id].vacancy).toBe(4);
  expect(update).toHaveBeenCalledWith("event", { eventTicketTypes: saved.eventTicketTypes, formId: null });
});

it("updates event details without writing ticket counts", async () => {
  const saved = await updateEventById(eventId, { paused: true });
  expect(saved).toMatchObject({
    eventId,
    name: "Social",
    organiser: { userId: "host" },
    paused: true,
    capacity: 30,
    vacancy: 4,
  });
  expect(runTransaction).toHaveBeenCalledTimes(1);
  expect(update).toHaveBeenCalledWith("event", { paused: true });
  expect(updateDoc).not.toHaveBeenCalled();
});

it("preserves bookings when changing general admission capacity", async () => {
  const saved = await updateEventById(eventId, { capacity: 32 });
  expect(saved.eventTicketTypes?.[id]).toEqual({ ...ticket, capacity: 32, vacancy: 6 });
  expect(update).toHaveBeenCalledWith("event", {
    "eventTicketTypes.general.capacity": 32,
    "eventTicketTypes.general.vacancy": 6,
  });
});

it("rejects direct vacancy changes", async () => {
  await expect(updateEventById(eventId, { vacancy: 10 })).rejects.toThrow("Change capacity");
  expect(updateDoc).not.toHaveBeenCalled();
  expect(update).not.toHaveBeenCalled();
});

it("uses the latest vacancy when Firestore retries after a booking", async () => {
  const attempt = (vacancy: number) => ({
    get: jest.fn().mockResolvedValue({
      exists: () => true,
      data: () => ({ eventTicketTypes: { [id]: { ...ticket, vacancy } } }),
    }),
    update,
  });
  (runTransaction as jest.Mock).mockImplementationOnce(async (_db, callback) => {
    await callback(attempt(4));
    return callback(attempt(3));
  });

  const saved = await updateEventById(eventId, {
    originalTicketTypes: original,
    eventTicketTypes: { [id]: { ...ticket, capacity: 32 } },
    name: "Friday social",
  });
  expect(saved.eventTicketTypes?.[id].vacancy).toBe(5);
  expect(update).toHaveBeenLastCalledWith("event", { name: "Friday social", eventTicketTypes: saved.eventTicketTypes });
});

describe("events with multiple ticket types and no General Admission", () => {
  const other = "other" as EventTicketTypeId;
  const types = {
    [id]: { ...ticket, name: "Singles" },
    [other]: { ...ticket, id: other, name: "Doubles" },
  };

  beforeEach(() => {
    const get = jest.fn().mockResolvedValue({
      exists: () => true,
      data: () => ({
        capacity: 100,
        vacancy: 100,
        eventTicketTypes: {
          [id]: { ...types[id], vacancy: 4 },
          [other]: { ...types[other], vacancy: 1 },
        },
      }),
    });
    (runTransaction as jest.Mock).mockImplementation((_db, callback) => callback({ get, update }));
  });

  it("uses each ticket type's current vacancy and ignores old event totals", async () => {
    const saved = await updateEventById(eventId, {
      originalTicketTypes: types,
      eventTicketTypes: { ...types, [id]: { ...types[id], capacity: 32 } },
    });
    expect(saved).toMatchObject({ capacity: 62, vacancy: 7 });
    expect(update).toHaveBeenCalledWith("event", {
      eventTicketTypes: {
        [id]: { ...types[id], capacity: 32, vacancy: 6 },
        [other]: { ...types[other], vacancy: 1 },
      },
    });
  });

  it("rejects an ambiguous capacity change without writing event totals", async () => {
    await expect(updateEventById(eventId, { capacity: 32 })).rejects.toThrow("Select a ticket type");
    expect(update).not.toHaveBeenCalled();
  });
});

it("preserves bookings for legacy events without ticket types", async () => {
  const get = jest.fn().mockResolvedValue({
    exists: () => true,
    data: () => ({ capacity: 30, vacancy: 4 }),
  });
  (runTransaction as jest.Mock).mockImplementationOnce((_db, callback) => callback({ get, update }));

  const saved = await updateEventById(eventId, { capacity: 32 });
  expect(saved).toMatchObject({ eventId, capacity: 32, vacancy: 6 });
  expect(update).toHaveBeenCalledWith("event", { capacity: 32, vacancy: 6 });
});
