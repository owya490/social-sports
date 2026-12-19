import Page, { generateMetadata } from "@/app/(footer)/event/[id]/[customEventLink]/page";
import { EMPTY_CUSTOM_EVENT_LINK } from "@/interfaces/CustomLinkTypes";
import { EndpointType } from "@/interfaces/FunctionsTypes";
import { UserId } from "@/interfaces/UserTypes";
import { saveCustomEventLink } from "@/services/src/events/customEventLinks/customEventLinksService";
import { getEventById } from "@/services/src/events/eventsService";
import { executeGlobalAppControllerFunction } from "@/services/src/functions/functionsUtils";
import { UserNotFoundError } from "@/services/src/users/userErrors";
import { getUsernameMapping } from "@/services/src/users/usersService";
import { getDoc, setDoc } from "firebase/firestore";

jest.mock("@/components/events/EventPage", () => ({ __esModule: true, default: () => null }));
jest.mock("@/services/src/firebase", () => ({ db: {} }));
jest.mock("@/observability/logger", () => ({
  Logger: jest.fn(() => ({ info: jest.fn(), warn: jest.fn(), error: jest.fn() })),
}));
jest.mock("@/services/src/events/eventsService", () => ({ getEventById: jest.fn() }));
jest.mock("@/services/src/events/eventsUtils/commonEventsUtils", () => ({
  generateEventPageMetadata: jest.fn(() => ({})),
}));
jest.mock("@/services/src/users/usersService", () => ({ getUsernameMapping: jest.fn() }));
jest.mock("@/services/src/functions/functionsUtils", () => ({ executeGlobalAppControllerFunction: jest.fn() }));
jest.mock("firebase/firestore", () => ({
  ...jest.requireActual("firebase/firestore"),
  doc: (_db: unknown, ...segments: string[]) => ({ path: segments.join("/") }),
  getDoc: jest.fn(),
  setDoc: jest.fn(),
}));

describe("custom event link page", () => {
  const params = Promise.resolve({ id: "organiser-name", customEventLink: "weekly" });
  const notFoundError = { digest: "NEXT_HTTP_ERROR_FALLBACK;404" };

  const renderEventId = async () => {
    const element = (await Page({ params })) as { props: { eventId: string } };
    return element.props.eventId;
  };

  const mockLink = (link?: object) => {
    (getDoc as jest.Mock).mockImplementation(({ path }: { path: string }) =>
      Promise.resolve({
        exists: () => link !== undefined && path === "CustomLinks/Events/organiser-1/weekly",
        data: () => link,
      })
    );
  };

  beforeEach(() => {
    (getUsernameMapping as jest.Mock).mockReset().mockResolvedValue({ userId: "organiser-1" });
    (getDoc as jest.Mock).mockReset();
    (getEventById as jest.Mock).mockReset();
  });

  it("opens the event that the link's eventReference names", async () => {
    // A link to a series keeps the series in referenceId and the latest event in eventReference.
    mockLink({
      customEventLink: "weekly",
      eventReference: "event-latest",
      referenceId: "template-1",
      referenceName: "Weekly Social",
      type: "recurring",
    });

    await expect(renderEventId()).resolves.toBe("event-latest");
    await generateMetadata({ params });
    expect(getUsernameMapping).toHaveBeenCalledWith("organiser-name");
    expect(getEventById).toHaveBeenCalledWith("event-latest", true, false);
  });

  it.each([null, ""])("returns not found when the link target is %j", async (eventReference) => {
    mockLink({ customEventLink: "weekly", referenceId: "template-1", type: "recurring", eventReference });

    await expect(renderEventId()).rejects.toMatchObject(notFoundError);
    await expect(generateMetadata({ params })).rejects.toMatchObject(notFoundError);
    expect(getEventById).not.toHaveBeenCalled();
  });

  it("returns not found when the link does not exist", async () => {
    mockLink(undefined);

    await expect(renderEventId()).rejects.toMatchObject(notFoundError);
  });

  it("returns not found when the username does not exist", async () => {
    (getUsernameMapping as jest.Mock).mockRejectedValue(new UserNotFoundError("organiser-name"));

    await expect(renderEventId()).rejects.toMatchObject(notFoundError);
    expect(getDoc).not.toHaveBeenCalled();
  });

  it("propagates Firestore failures from the page and metadata", async () => {
    const error = new Error("Firestore unavailable");
    (getDoc as jest.Mock).mockRejectedValue(error);

    await expect(renderEventId()).rejects.toBe(error);
    await expect(generateMetadata({ params })).rejects.toBe(error);
  });
});

describe("custom event link saves", () => {
  const userId = "organiser-1" as UserId;
  const link = { ...EMPTY_CUSTOM_EVENT_LINK, id: "link-1", customEventLink: "weekly" };

  beforeEach(() => jest.clearAllMocks());

  it("uses the target returned by GAC for a recurring link", async () => {
    const recurring = { ...link, type: "recurring" as const, referenceId: "series-1" };
    const saved = { ...recurring, eventReference: "event-next" };
    jest.mocked(executeGlobalAppControllerFunction).mockResolvedValue(saved);

    await expect(saveCustomEventLink(userId, recurring)).resolves.toEqual(saved);
    expect(executeGlobalAppControllerFunction).toHaveBeenCalledWith(
      EndpointType.SAVE_RECURRENCE_CUSTOM_LINK, recurring, { attachAuth: true }
    );
    expect(setDoc).not.toHaveBeenCalled();
  });

  it("keeps event link writes in Firestore", async () => {
    await expect(saveCustomEventLink(userId, link)).resolves.toEqual(link);
    expect(setDoc).toHaveBeenCalledWith({ path: "CustomLinks/Events/organiser-1/weekly" }, link);
    expect(executeGlobalAppControllerFunction).not.toHaveBeenCalled();
  });
});
