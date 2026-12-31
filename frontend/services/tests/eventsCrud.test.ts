import { EventTicketTypeId } from "@/interfaces/EventTicketTypeTypes";
import { EventId } from "@/interfaces/EventTypes";
import { ConflictError } from "@/interfaces/exceptions/ConflictError";
import { EndpointType } from "@/interfaces/FunctionsTypes";
import { PublicUserData, UserId } from "@/interfaces/UserTypes";
import { archiveAndDeleteEvent, updateEventTicketType, updateTicketTypeForm } from "@/services/src/events/eventsService";
import { auth } from "@/services/src/firebase";
import { findEventDocRef } from "@/services/src/events/eventsUtils/commonEventsUtils";
import { executeGlobalAppControllerFunction } from "@/services/src/functions/functionsUtils";
import { sendEmailOnDeleteEventV2 } from "@/services/src/loops/loopsService";
import { getPublicUserById } from "@/services/src/users/usersService";
import { DocumentData, DocumentReference, getDocFromServer, writeBatch } from "firebase/firestore";

jest.mock("@/services/src/firebase", () => ({ db: {}, auth: { currentUser: {} } }));
jest.mock("@/observability/logger", () => ({
  Logger: jest.fn(() => ({ info: jest.fn(), warn: jest.fn(), error: jest.fn() })),
}));
jest.mock("@/services/src/firebaseFunctionsService", () => ({}));
jest.mock("@/services/src/functions/functionsUtils", () => ({ executeGlobalAppControllerFunction: jest.fn() }));
jest.mock("@/services/src/loops/loopsService", () => ({ sendEmailOnDeleteEventV2: jest.fn() }));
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
  getDocFromServer: jest.fn(),
  writeBatch: jest.fn(),
  arrayRemove: (...values: unknown[]) => ({ arrayRemove: values }),
  arrayUnion: (...values: unknown[]) => ({ arrayUnion: values }),
}));

it.each([
  ["capacity", { capacity: 12 }],
  ["price", { price: 150 }],
  ["name", { name: "Early bird" }],
])("sends only the changed %s of a ticket type", async (_field, change) => {
  const eventId = "event-1" as EventId;
  const id = "general" as EventTicketTypeId;
  const ticket = { id, name: "General Admission", price: 100, capacity: 10, vacancy: 8 };
  await updateEventTicketType(eventId, id, ticket, { ...ticket, ...change });

  expect(jest.mocked(executeGlobalAppControllerFunction).mock.calls.at(-1)?.[1]).toStrictEqual({
    eventId,
    ticketTypeId: id,
    action: "UPDATE",
    name: undefined,
    price: undefined,
    capacity: undefined,
    ...change,
  });
});

it("sends every field of a new ticket type", async () => {
  const eventId = "event-1" as EventId;
  const id = "vip" as EventTicketTypeId;
  await updateEventTicketType(eventId, id, undefined, { id, name: "VIP", price: 0, capacity: 5, vacancy: 5 });

  expect(executeGlobalAppControllerFunction).toHaveBeenCalledWith(
    "UPDATE_EVENT_TICKET_TYPE",
    { eventId, ticketTypeId: id, action: "ADD", name: "VIP", price: 0, capacity: 5 },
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
  const eventPath = "Events/Active/Public/event-1";
  const organiserPath = "Users/Active/Private/organiser-1";
  let operations: unknown[][];
  let commit: jest.Mock;

  const mockDocuments = (documents: Record<string, object>) => {
    (getDocFromServer as jest.Mock).mockImplementation(({ path }: { path: string }) => {
      return Promise.resolve({ exists: () => path in documents, data: () => documents[path] });
    });
  };

  beforeEach(() => {
    jest.clearAllMocks();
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
      path: eventPath,
    } as unknown as DocumentReference<DocumentData, DocumentData>);
    jest.mocked(getPublicUserById).mockResolvedValue({ publicUpcomingOrganiserEvents: [] } as unknown as PublicUserData);
    jest.mocked(executeGlobalAppControllerFunction).mockResolvedValue("ORDINARY_EVENT");
  });

  afterEach(() => {
    jest.useRealTimers();
  });

  it("archives the event and removes it from the organiser lists in one batch", async () => {
    mockDocuments({
      [eventPath]: eventData,
      [organiserPath]: { contactInformation: { email: "contact@example.com" }, recurrenceTemplates: ["series-1", "deleted-series"] },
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
    expect(sendEmailOnDeleteEventV2).toHaveBeenCalledTimes(1);
    expect(sendEmailOnDeleteEventV2).toHaveBeenCalledWith(eventId);
    expect(executeGlobalAppControllerFunction).toHaveBeenCalledTimes(1);
  });

  it("uses the browser batch for a session whose series was deleted", async () => {
    mockDocuments({ [eventPath]: { ...eventData, recurrenceTemplateId: "removed-series" }, [organiserPath]: {} });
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
    expect(sendEmailOnDeleteEventV2).toHaveBeenCalledWith(eventId);
    expect(executeGlobalAppControllerFunction).toHaveBeenCalledTimes(1);
  });

  it.each(["DELETED", "ALREADY_DELETED", "EMAIL_INCOMPLETE", "EMAIL_REVIEW_REQUIRED"])(
    "uses only authenticated GAC for %s, even after the live event is gone", async (result) => {
      jest.mocked(executeGlobalAppControllerFunction).mockResolvedValue(result);
      await expect(archiveAndDeleteEvent(eventId, userId, "login@example.com")).resolves.toBe(result);
      expect(executeGlobalAppControllerFunction).toHaveBeenCalledWith(
        EndpointType.DELETE_RECURRENCE_SESSION, { eventId }, { attachAuth: true }
      );
      expect(findEventDocRef).not.toHaveBeenCalled();
      expect(getDocFromServer).not.toHaveBeenCalled();
      expect(writeBatch).not.toHaveBeenCalled();
      expect(sendEmailOnDeleteEventV2).not.toHaveBeenCalled();
    }
  );

  it("does not retry a series conflict as an ordinary delete", async () => {
    jest.mocked(executeGlobalAppControllerFunction).mockRejectedValue(new ConflictError("held"));
    await expect(archiveAndDeleteEvent(eventId, userId, "login@example.com")).rejects.toThrow("Contact support");
    expect(writeBatch).not.toHaveBeenCalled();
  });

  it.each([null, false, true, "UNKNOWN", new Error("not found")])(
    "never falls back to browser deletion after an invalid or failed result %p",
    async (result) => {
      if (result instanceof Error) {
        jest.mocked(executeGlobalAppControllerFunction).mockRejectedValue(result);
      } else {
        jest.mocked(executeGlobalAppControllerFunction).mockResolvedValue(result);
      }
      await expect(archiveAndDeleteEvent(eventId, userId, "login@example.com")).rejects.toThrow(
        "Could not confirm the deletion. Try again."
      );
      expect(findEventDocRef).not.toHaveBeenCalled();
      expect(writeBatch).not.toHaveBeenCalled();
      expect(sendEmailOnDeleteEventV2).not.toHaveBeenCalled();
    }
  );

  it.each(["auth/user-token-expired", "auth/network-request-failed", "no user"])(
    "asks for a new sign-in only when the login is the problem: %s",
    async (failure) => {
      const login = auth as unknown as { currentUser: object | null };
      if (failure === "no user") login.currentUser = null;
      jest.mocked(executeGlobalAppControllerFunction).mockRejectedValue(Object.assign(new Error(), { code: failure }));
      await expect(archiveAndDeleteEvent(eventId, userId, "login@example.com")).rejects.toThrow(
        failure === "auth/network-request-failed" ? "Try again." : "Sign in again to delete this event."
      );
      expect(writeBatch).not.toHaveBeenCalled();
      login.currentUser = {};
    }
  );

  it("throws and commits nothing when the event does not exist", async () => {
    mockDocuments({});

    await expect(archiveAndDeleteEvent(eventId, userId, "login@example.com")).rejects.toThrow(
      "Event with ID event-1 not found."
    );
    expect(operations).toEqual([]);
    expect(commit).not.toHaveBeenCalled();
  });
});
