import { EventCollection, EventCollectionId } from "@/interfaces/EventCollectionTypes";
import { updateEventCollectionMembership } from "@/services/src/eventCollections/eventCollectionsService";

const mockUpdate = jest.fn();
const mockCommit = jest.fn();

jest.mock("firebase/firestore", () => ({
  arrayRemove: (...values: string[]) => ({ arrayRemove: values }),
  arrayUnion: (...values: string[]) => ({ arrayUnion: values }),
  doc: () => "collection",
  writeBatch: () => ({ update: mockUpdate, commit: mockCommit }),
}));
jest.mock("@/observability/logger", () => ({
  Logger: jest.fn(() => ({ info: jest.fn(), warn: jest.fn(), error: jest.fn() })),
}));
jest.mock("@/services/src/firebase", () => ({ db: {} }));
jest.mock("@/services/src/users/usersService", () => ({}));

type Membership = Pick<EventCollection, "eventIds" | "recurringEventTemplateIds">;
const save = (opened: Membership, chosen: Membership) =>
  updateEventCollectionMembership("collection-1" as EventCollectionId, false, opened, chosen);

beforeEach(() => jest.clearAllMocks());

it("writes only the members that the organiser added or removed", async () => {
  await save(
    { eventIds: ["kept", "unticked"], recurringEventTemplateIds: ["series"] } as Membership,
    { eventIds: ["kept", "ticked"], recurringEventTemplateIds: ["series"] } as Membership
  );

  expect(mockUpdate.mock.calls).toEqual([
    ["collection", { eventIds: { arrayRemove: ["unticked"] } }],
    ["collection", { eventIds: { arrayUnion: ["ticked"] } }],
  ]);
  expect(mockCommit).toHaveBeenCalledTimes(1);
});

it("writes nothing when the membership did not change", async () => {
  const members = { eventIds: ["kept"], recurringEventTemplateIds: ["series"] } as Membership;
  await save(members, members);

  expect(mockUpdate).not.toHaveBeenCalled();
});
