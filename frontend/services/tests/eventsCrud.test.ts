import { EventTicketTypeId } from "@/interfaces/EventTicketTypeTypes";
import { EventId } from "@/interfaces/EventTypes";
import { PublicUserData, UserId } from "@/interfaces/UserTypes";
import { executeGlobalAppControllerFunction } from "@/services/src/functions/functionsUtils";
import { archiveAndDeleteEvent, updateEventTicketType, updateTicketTypeForm } from "@/services/src/events/eventsService";
import { findEventDocRef } from "@/services/src/events/eventsUtils/commonEventsUtils";
import { getPublicUserById } from "@/services/src/users/usersService";
import { DocumentData, DocumentReference, getDoc, writeBatch } from "firebase/firestore";

jest.mock("@/services/src/functions/functionsUtils", () => ({ executeGlobalAppControllerFunction: jest.fn() }));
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
  writeBatch: jest.fn(),
  arrayRemove: (...values: unknown[]) => ({ arrayRemove: values }),
  arrayUnion: (...values: unknown[]) => ({ arrayUnion: values }),
}));

it("sends the requested capacity without the browser vacancy", async () => {
  const eventId = "event-1" as EventId;
  const id = "general" as EventTicketTypeId;
  const ticket = { id, name: "General Admission", price: 100, capacity: 10, vacancy: 8 };
  await updateEventTicketType(eventId, id, ticket, { ...ticket, capacity: 12 });

  expect(executeGlobalAppControllerFunction).toHaveBeenCalledWith(
    "UPDATE_EVENT_TICKET_TYPE",
    { eventId, ticketTypeId: id, action: "UPDATE", name: ticket.name, price: 100, capacity: 12 },
    { attachAuth: true }
  );
});

it("detaches a form through the ticket transaction", async () => {
  const eventId = "event-1" as EventId;
  const ticketTypeId = "vip" as EventTicketTypeId;
  await updateTicketTypeForm(eventId, ticketTypeId, null);

  expect(executeGlobalAppControllerFunction).toHaveBeenCalledWith(
    "UPDATE_EVENT_TICKET_TYPE",
    { eventId, ticketTypeId, action: "SET_FORM", formId: null },
    { attachAuth: true }
  );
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
