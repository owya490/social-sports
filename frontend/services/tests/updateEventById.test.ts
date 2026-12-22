import { EventId } from "@/interfaces/EventTypes";
import { EventTicketTypeId } from "@/interfaces/EventTicketTypeTypes";
import { runTransaction, updateDoc } from "firebase/firestore";
import { updateEventById } from "../src/events/eventsService";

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
    data: () => ({ eventTicketTypes: { [id]: { ...ticket, vacancy: 4 } } }),
  });
  (runTransaction as jest.Mock).mockImplementation((_db, callback) => callback({ get, update }));
});

it("keeps four places after six bookings while the organiser edits the price", async () => {
  const eventTicketTypes = { [id]: { ...ticket, price: 600 } };
  const saved = await updateEventById(eventId, { originalTicketTypes: original, eventTicketTypes });
  expect(saved).toEqual({ [id]: { ...ticket, price: 600, vacancy: 4 } });
  expect(update).toHaveBeenCalledWith("event", { eventTicketTypes: saved });
});

it("adds only the change in capacity to the current vacancy", async () => {
  const eventTicketTypes = { [id]: { ...ticket, capacity: 32 } };
  const saved = await updateEventById(eventId, { originalTicketTypes: original, eventTicketTypes });
  expect(saved[id].vacancy).toBe(6);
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
  expect(saved[id].vacancy).toBe(4);
  expect(update).toHaveBeenCalledWith("event", { eventTicketTypes: saved, formId: null });
});

it("updates event details without writing ticket counts", async () => {
  await updateEventById(eventId, { paused: true });
  expect(runTransaction).toHaveBeenCalledTimes(1);
  expect(update).toHaveBeenCalledWith("event", { paused: true });
  expect(updateDoc).not.toHaveBeenCalled();
});

it("preserves bookings when changing general admission capacity", async () => {
  await updateEventById(eventId, { capacity: 32 });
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
  expect(saved[id].vacancy).toBe(5);
  expect(update).toHaveBeenLastCalledWith("event", { name: "Friday social", eventTicketTypes: saved });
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
    await updateEventById(eventId, {
      originalTicketTypes: types,
      eventTicketTypes: { ...types, [id]: { ...types[id], capacity: 32 } },
    });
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
