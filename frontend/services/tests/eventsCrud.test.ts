import { EventId } from "@/interfaces/EventTypes";
import { EndpointType } from "@/interfaces/FunctionsTypes";
import { PublicUserData, UserId } from "@/interfaces/UserTypes";
import { archiveAndDeleteEvent } from "@/services/src/events/eventsService";
import { findEventDocRef } from "@/services/src/events/eventsUtils/commonEventsUtils";
import { executeGlobalAppControllerFunction } from "@/services/src/functions/functionsUtils";
import { sendEmailOnDeleteEventV2 } from "@/services/src/loops/loopsService";
import { getPublicUserById } from "@/services/src/users/usersService";
import { DocumentData, DocumentReference, getDocFromServer, writeBatch } from "firebase/firestore";

jest.mock("@/services/src/firebase", () => ({ db: {} }));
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

describe("archiveAndDeleteEvent", () => {
  const eventId = "event-1" as EventId;
  const userId = "organiser-1" as UserId;
  const eventData = { name: "Weekly Social", organiserId: userId, isPrivate: false };
  const eventPath = "Events/Active/Public/event-1";
  const organiserPath = "Users/Active/Private/organiser-1";
  const seriesPath = "RecurringEvents/Active/Public/series-1";
  let operations: unknown[][];
  let commit: jest.Mock;

  const mockDocuments = (documents: Record<string, object>, unreadablePath?: string) => {
    (getDocFromServer as jest.Mock).mockImplementation(({ path }: { path: string }) => {
      if (path === unreadablePath) {
        return Promise.reject(new Error("permission-denied"));
      }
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
    jest.mocked(executeGlobalAppControllerFunction).mockResolvedValue(true);
  });

  afterEach(() => {
    jest.useRealTimers();
  });

  it("archives the event and removes it from the organiser lists in one batch", async () => {
    mockDocuments({
      [eventPath]: eventData,
      [organiserPath]: { contactInformation: { email: "contact@example.com" }, recurrenceTemplates: ["series-1", "deleted-series"] },
      [seriesPath]: { recurrenceData: { pastRecurrences: { "2026-08-24": "event-2" } } },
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
    expect(executeGlobalAppControllerFunction).not.toHaveBeenCalled();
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
    expect(executeGlobalAppControllerFunction).not.toHaveBeenCalled();
  });

  it.each([
    { source: "the backlink", fields: { recurrenceTemplateId: "series-1" }, series: {} },
    { source: "the schedule", fields: {}, series: { schedule: { dates: { "2026-08-24": { eventId } } } } },
    { source: "the past recurrences map", fields: {}, series: { recurrenceData: { pastRecurrences: { "2026-08-24": eventId } } } },
  ])("uses only authenticated GAC when $source identifies a session", async ({ fields, series }) => {
    mockDocuments({
      [eventPath]: { ...eventData, ...fields },
      [organiserPath]: { recurrenceTemplates: ["series-1"] },
      [seriesPath]: {},
      "RecurringEvents/InActive/Private/series-1": series,
    });

    await archiveAndDeleteEvent(eventId, userId, "login@example.com");

    expect(executeGlobalAppControllerFunction).toHaveBeenCalledTimes(1);
    expect(executeGlobalAppControllerFunction).toHaveBeenCalledWith(
      EndpointType.DELETE_RECURRENCE_SESSION, { eventId }, { attachAuth: true }
    );
    expect(writeBatch).not.toHaveBeenCalled();
    expect(sendEmailOnDeleteEventV2).not.toHaveBeenCalled();
  });

  it("stops deletion when another series read fails after a match", async () => {
    mockDocuments({
      [eventPath]: eventData,
      [organiserPath]: { recurrenceTemplates: ["series-1", "series-2"] },
      [seriesPath]: { recurrenceData: { pastRecurrences: { "2026-08-24": eventId } } },
    }, "RecurringEvents/Active/Private/series-2");

    await expect(archiveAndDeleteEvent(eventId, userId, "login@example.com")).rejects.toThrow(
      "Could not check this event. Try again."
    );
    expect(executeGlobalAppControllerFunction).not.toHaveBeenCalled();
    expect(writeBatch).not.toHaveBeenCalled();
    expect(sendEmailOnDeleteEventV2).not.toHaveBeenCalled();
  });

  it.each([
    { schedule: "invalid" },
    { schedule: { dates: { "2026-08-24": "invalid" } } },
    { recurrenceData: { pastRecurrences: { "2026-08-24": { eventId } } } },
  ])("stops deletion for malformed series data %j", async (series) => {
    mockDocuments({
      [eventPath]: eventData,
      [organiserPath]: { recurrenceTemplates: ["series-1"] },
      [seriesPath]: series,
    });

    await expect(archiveAndDeleteEvent(eventId, userId, "login@example.com")).rejects.toThrow(
      "Could not check this event. Try again."
    );
    expect(executeGlobalAppControllerFunction).not.toHaveBeenCalled();
    expect(writeBatch).not.toHaveBeenCalled();
    expect(sendEmailOnDeleteEventV2).not.toHaveBeenCalled();
  });

  it("returns the GAC email failure without sending a browser email", async () => {
    mockDocuments({
      [eventPath]: { ...eventData, recurrenceTemplateId: "series-1" },
      [organiserPath]: { recurrenceTemplates: ["series-1"] },
      [seriesPath]: {},
    });
    jest.mocked(executeGlobalAppControllerFunction).mockResolvedValue(false);

    await expect(archiveAndDeleteEvent(eventId, userId, "login@example.com")).resolves.toBe(false);

    expect(writeBatch).not.toHaveBeenCalled();
    expect(sendEmailOnDeleteEventV2).not.toHaveBeenCalled();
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
