import { EventId } from "@/interfaces/EventTypes";
import { EventTicketTypeId } from "@/interfaces/EventTicketTypeTypes";
import { runTransaction } from "firebase/firestore";
import { updateEventTicketTypes } from "../src/events/eventsService";

jest.mock("../src/firebase", () => ({ db: {} }));
jest.mock("../src/events/eventsUtils/commonEventsUtils", () => ({
  findEventDocRef: jest.fn().mockResolvedValue("event"),
}));
jest.mock("firebase/firestore", () => ({
  ...jest.requireActual("firebase/firestore"),
  runTransaction: jest.fn(),
}));

const id = "general" as EventTicketTypeId;
const eventId = "event" as EventId;
const ticket = { id, name: "General Admission", capacity: 30, vacancy: 10, price: 500 };
const original = { [id]: ticket };
const update = jest.fn();

beforeEach(() => {
  update.mockClear();
  const get = jest.fn().mockResolvedValue({
    exists: () => true,
    data: () => ({ eventTicketTypes: { [id]: { ...ticket, vacancy: 4 } } }),
  });
  (runTransaction as jest.Mock).mockImplementation((_db, callback) => callback({ get, update }));
});

it("keeps four places after six bookings while the organiser edits the price", async () => {
  const eventTicketTypes = { [id]: { ...ticket, price: 600 } };
  const saved = await updateEventTicketTypes(eventId, original, eventTicketTypes);
  expect(saved).toEqual({ [id]: { ...ticket, price: 600, vacancy: 4 } });
  expect(update).toHaveBeenCalledWith("event", { eventTicketTypes: saved });
});

it("adds only the change in capacity to the current vacancy", async () => {
  const eventTicketTypes = { [id]: { ...ticket, capacity: 32 } };
  const saved = await updateEventTicketTypes(eventId, original, eventTicketTypes);
  expect(saved[id].vacancy).toBe(6);
});

it("rejects capacity below the current booking count", async () => {
  const eventTicketTypes = { [id]: { ...ticket, capacity: 25 } };
  await expect(updateEventTicketTypes(eventId, original, eventTicketTypes)).rejects.toThrow("Capacity");
  expect(update).not.toHaveBeenCalled();
});

it("blocks deletion when bookings arrived after the editor opened", async () => {
  const empty = { [id]: { ...ticket, vacancy: 30 } };
  await expect(updateEventTicketTypes(eventId, empty, {})).rejects.toThrow("Cannot delete");
  expect(update).not.toHaveBeenCalled();
});

it("does not undo another organiser's capacity change", async () => {
  const old = { [id]: { ...ticket, capacity: 36 } };
  await expect(updateEventTicketTypes(eventId, old, old)).rejects.toThrow("Reload");
  expect(update).not.toHaveBeenCalled();
});

it("keeps current vacancy when removing a registration form", async () => {
  const next = { [id]: { ...ticket, formId: null } };
  const saved = await updateEventTicketTypes(eventId, original, next, { formId: null });
  expect(saved[id].vacancy).toBe(4);
  expect(update).toHaveBeenCalledWith("event", { eventTicketTypes: saved, formId: null });
});
