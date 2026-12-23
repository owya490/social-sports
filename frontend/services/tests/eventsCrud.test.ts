import { EventTicketTypeId } from "@/interfaces/EventTicketTypeTypes";
import { EventId } from "@/interfaces/EventTypes";
import { PublicUserData, UserId } from "@/interfaces/UserTypes";
import {
  archiveAndDeleteEvent,
  updateEventById,
  updateEventCapacityById,
  updateEventTicketType,
} from "@/services/src/events/eventsService";
import { findEventDocRef } from "@/services/src/events/eventsUtils/commonEventsUtils";
import { getPublicUserById } from "@/services/src/users/usersService";
import { DocumentData, DocumentReference, deleteField, getDoc, runTransaction, updateDoc, writeBatch } from "firebase/firestore";

jest.mock("@/services/src/firebase", () => ({ db: {} }));
jest.mock("@/observability/logger", () => ({
  Logger: jest.fn(() => ({ info: jest.fn(), warn: jest.fn(), error: jest.fn() })),
}));
jest.mock("@/services/src/firebaseFunctionsService", () => ({}));
jest.mock("@/services/src/users/usersService", () => ({
  getPrivateUserById: jest.fn(),
  getPublicUserById: jest.fn(),
}));
jest.mock("@/services/src/users/usersUtils/getUsersUtils", () => ({}));
jest.mock("@/services/src/events/eventsMetadata/eventsMetadataUtils/getEventsMetadataUtils", () => ({}));
jest.mock("@/services/src/events/eventsUtils/commonEventsUtils", () => ({ findEventDocRef: jest.fn() }));
jest.mock("@/services/src/events/eventsUtils/createEventsUtils", () => ({}));
jest.mock("@/services/src/events/eventsUtils/getEventsUtils", () => ({}));
jest.mock("firebase/firestore", () => ({
  ...jest.requireActual("firebase/firestore"),
  doc: (_db: unknown, ...segments: string[]) => ({ path: segments.join("/") }),
  getDoc: jest.fn(),
  runTransaction: jest.fn(),
  updateDoc: jest.fn(),
  writeBatch: jest.fn(),
  arrayRemove: (...values: unknown[]) => ({ arrayRemove: values }),
  arrayUnion: (...values: unknown[]) => ({ arrayUnion: values }),
}));

describe("event inventory updates", () => {
  const eventId = "event-1" as EventId;
  const ref = { path: "Events/Active/Public/event-1" };
  const id = "general" as EventTicketTypeId;
  const ticket = { id, name: "General Admission", price: 100, capacity: 10, vacancy: 8 };
  const original = { [id]: ticket };
  const update = jest.fn();
  const snapshot = (data: object) => ({ exists: () => true, data: () => data });
  const get = jest.fn();

  beforeEach(() => {
    update.mockClear();
    get.mockResolvedValue(snapshot({ eventTicketTypes: { [id]: { ...ticket, vacancy: 5 } } }));
    (findEventDocRef as jest.Mock).mockResolvedValue(ref);
    (runTransaction as jest.Mock).mockImplementation((_db, callback) => callback({ get, update }));
  });

  it("saves ordinary event fields without a transaction", async () => {
    jest.mocked(runTransaction).mockClear();
    await updateEventById(eventId, { paused: true });
    expect(updateDoc).toHaveBeenCalledWith(ref, { paused: true });
    expect(runTransaction).not.toHaveBeenCalled();
  });

  it("uses the latest booking count when Firestore retries a capacity edit", async () => {
    get.mockResolvedValueOnce(snapshot({ eventTicketTypes: original }));
    (runTransaction as jest.Mock).mockImplementationOnce(async (_db, callback) => {
      await callback({ get, update: jest.fn() });
      return callback({ get, update });
    });
    const saved = await updateEventTicketType(eventId, { action: "update", id, changes: { capacity: 12 } });

    expect(get).toHaveBeenCalledWith(ref);
    expect(saved?.[id].vacancy).toBe(7);
    expect(update).toHaveBeenCalledWith(ref, {
      "eventTicketTypes.general": { ...ticket, capacity: 12, vacancy: 7 },
    });
  });

  it("keeps the current capacity and vacancy when the organiser changes a form", async () => {
    const current = { ...ticket, capacity: 14, vacancy: 9 };
    get.mockResolvedValueOnce(snapshot({ eventTicketTypes: { [id]: current } }));
    await updateEventTicketType(eventId, { action: "update", id, changes: { formId: null } });
    expect(update).toHaveBeenCalledWith(ref, { "eventTicketTypes.general": { ...current, formId: null } });
  });

  it("writes only the new ticket type", async () => {
    const vipId = "vip" as EventTicketTypeId;
    const fields = { name: "VIP", price: 200, capacity: 4 };
    await updateEventTicketType(eventId, { action: "add", id: vipId, fields });
    expect(update).toHaveBeenCalledWith(ref, {
      "eventTicketTypes.vip": { ...fields, id: vipId, vacancy: 4 },
    });
  });

  it("deletes only the selected ticket type when it has no bookings", async () => {
    const vipId = "vip" as EventTicketTypeId;
    const vip = { ...ticket, id: vipId, name: "VIP", vacancy: ticket.capacity };
    get.mockResolvedValueOnce(snapshot({ eventTicketTypes: { ...original, [vipId]: vip } }));

    const saved = await updateEventTicketType(eventId, { action: "delete", id: vipId });
    expect(saved).toEqual(original);
    expect(update).toHaveBeenCalledWith(ref, { "eventTicketTypes.vip": deleteField() });
  });

  it("rejects deletion after a booking", async () => {
    await expect(updateEventTicketType(eventId, { action: "delete", id })).rejects.toThrow("bookings");
    expect(update).not.toHaveBeenCalled();
  });

  it("rejects a capacity below the current booking count", async () => {
    await expect(updateEventCapacityById(eventId, 4)).resolves.toBe(false);
    expect(update).not.toHaveBeenCalled();
  });

  it("calculates vacancy from current bookings on a legacy event", async () => {
    get.mockResolvedValueOnce(snapshot({ capacity: 10, vacancy: 5 }));
    await expect(updateEventCapacityById(eventId, 12)).resolves.toBe(true);
    expect(update).toHaveBeenCalledWith(ref, { capacity: 12, vacancy: 7 });
  });
});

describe("archiveAndDeleteEvent", () => {
  const eventId = "event-1" as EventId;
  const userId = "organiser-1" as UserId;
  const eventData = { name: "Weekly Social", organiserId: userId, isPrivate: false };
  let operations: unknown[][];
  let commit: jest.Mock;

  const mockDocuments = (documents: Record<string, object>) => {
    (getDoc as jest.Mock).mockImplementation(({ path }: { path: string }) =>
      Promise.resolve({ exists: () => path in documents, data: () => documents[path] })
    );
  };

  beforeEach(() => {
    jest.useFakeTimers({ now: new Date("2026-08-25T00:00:00.000Z") });
    operations = [];
    commit = jest.fn().mockResolvedValue(undefined);
    (writeBatch as jest.Mock).mockReturnValue({
      set: (ref: { path: string }, data: object) => operations.push(["set", ref.path, data]),
      delete: (ref: { path: string }) => operations.push(["delete", ref.path]),
      update: (ref: { path: string }, data: object) => operations.push(["update", ref.path, data]),
      commit,
    });
    (findEventDocRef as jest.Mock).mockResolvedValue({
      path: "Events/Active/Public/event-1",
    } as unknown as DocumentReference<DocumentData, DocumentData>);
  });

  afterEach(() => {
    jest.useRealTimers();
  });

  it("archives the event and removes it from the organiser lists in one batch", async () => {
    mockDocuments({
      "Events/Active/Public/event-1": eventData,
      "Users/Active/Private/organiser-1": { contactInformation: { email: "contact@example.com" } },
    });
    (getPublicUserById as jest.Mock).mockResolvedValue({
      publicUpcomingOrganiserEvents: ["event-1", "event-2"],
    } as unknown as PublicUserData);

    await archiveAndDeleteEvent(eventId, userId, "login@example.com");

    // The batch writes nothing for the recurrence template, custom links or collections.
    expect(operations).toEqual([
      [
        "set",
        "DeletedEvents/event-1",
        { ...eventData, userEmail: "contact@example.com", deletedAt: "2026-08-25T00:00:00.000Z" },
      ],
      ["delete", "Events/Active/Public/event-1"],
      [
        "update",
        "Users/Active/Private/organiser-1",
        { organiserEvents: { arrayRemove: ["event-1"] }, deletedEvents: { arrayUnion: ["event-1"] } },
      ],
      [
        "update",
        "Users/Active/Public/organiser-1",
        { publicUpcomingOrganiserEvents: { arrayRemove: ["event-1"] } },
      ],
    ]);
    expect(commit).toHaveBeenCalledTimes(1);
  });

  it("uses the given email and leaves the public user when the event is not listed there", async () => {
    mockDocuments({ "Events/Active/Public/event-1": eventData });
    (getPublicUserById as jest.Mock).mockResolvedValue({
      publicUpcomingOrganiserEvents: ["event-2"],
    } as unknown as PublicUserData);

    await archiveAndDeleteEvent(eventId, userId, "login@example.com");

    expect(operations.map((operation) => operation.slice(0, 2))).toEqual([
      ["set", "DeletedEvents/event-1"],
      ["delete", "Events/Active/Public/event-1"],
      ["update", "Users/Active/Private/organiser-1"],
    ]);
    expect(operations[0][2]).toEqual(expect.objectContaining({ userEmail: "login@example.com" }));
  });

  it("throws and commits nothing when the event does not exist", async () => {
    mockDocuments({});

    await expect(archiveAndDeleteEvent(eventId, userId, "login@example.com")).rejects.toThrow(
      "Event with ID event-1 not found."
    );
    expect(operations).toEqual([]);
    expect(commit).not.toHaveBeenCalled();
  });
});
