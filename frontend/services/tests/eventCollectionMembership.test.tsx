import { ReactElement, ReactNode } from "react";
import OrganiserCollectionHubV2Page from "@/app/(no-footer)/organiser/v2/event/event-collection/[id]/page";

type Stored = Record<string, string[] | string | boolean>;
type Change = string[] | { union: string[] } | { remove: string[] };
let mockStored: Stored;
const mockUpdate = (changes: Record<string, Change>) => {
  for (const [field, change] of Object.entries(changes)) {
    const current = mockStored[field] as string[];
    if (Array.isArray(change)) mockStored[field] = change;
    else if ("union" in change) mockStored[field] = Array.from(new Set([...current, ...change.union]));
    else mockStored[field] = current.filter((id) => !change.remove.includes(id));
  }
};

jest.mock("firebase/firestore", () => ({
  arrayRemove: (...remove: string[]) => ({ remove }),
  arrayUnion: (...union: string[]) => ({ union }),
  doc: () => ({}),
  getDoc: async () => ({ exists: () => true, data: () => ({ ...mockStored }) }),
  updateDoc: async (_ref: unknown, changes: Record<string, Change>) => mockUpdate(changes),
  writeBatch: () => {
    const changes: Record<string, Change>[] = [];
    return {
      update: (_ref: unknown, change: Record<string, Change>) => changes.push(change),
      commit: async () => changes.forEach(mockUpdate),
    };
  },
}));
jest.mock("next/navigation", () => {
  const router = { push: jest.fn() };
  return { useParams: () => ({ id: "collection-1" }), useRouter: () => router };
});
jest.mock("@/components/utility/UserContext", () => ({ useUser: () => ({ user: { userId: "organiser" } }) }));
jest.mock("@/components/organiser/v2/collection-hub/CollectionHubHeader", () => ({ CollectionHubHeader: () => null }));
jest.mock("@/components/organiser/v2/collection-hub/CollectionHubDetails", () => ({
  CollectionHubDetails: () => null,
}));
jest.mock("@/components/organiser/v2/collection-hub/CollectionHubEvents", () => ({ CollectionHubEvents: () => null }));
jest.mock("@/components/organiser/v2/collection-hub/CollectionHubNav", () => ({ CollectionHubNav: () => null }));
jest.mock("@/components/organiser/v2/collection-hub/CollectionHubSettings", () => ({
  CollectionHubSettings: () => null,
}));
jest.mock("@/observability/logger", () => ({
  Logger: jest.fn(() => ({ info: jest.fn(), warn: jest.fn(), error: jest.fn() })),
}));
jest.mock("@/services/src/firebase", () => ({ db: {} }));
jest.mock("@/services/src/users/usersService", () => ({}));
jest.mock("@/services/src/urlUtils", () => ({ getErrorUrl: () => "/error" }));
jest.mock("@/services/src/events/eventsService", () => ({
  getEventById: async (eventId: string) => ({ eventId, startDate: { toDate: () => new Date(0) } }),
}));
jest.mock("@/services/src/organiser/organiserEventsService", () => ({ getOrganiserEvents: async () => [] }));
jest.mock("@/services/src/recurringEvents/recurringEventsService", () => ({
  getOrganiserRecurrenceTemplates: async () => [],
  getRecurrenceTemplate: async (recurrenceTemplateId: string) => ({
    recurrenceTemplateId,
    eventData: { startDate: { toMillis: () => 0 } },
  }),
}));

// The props that the test reads from the hub sections.
type SectionProps = {
  children?: ReactNode;
  events: { eventId: string }[];
  selectedEventIds: Set<string>;
  selectedTemplateIds: Set<string>;
  onOpenEvents: () => void;
  onOpenAdd: (filter: "events") => Promise<void>;
  onToggleEvent: (eventId: string) => void;
  onSaveMembership: (eventIds: string[], templateIds: string[]) => Promise<void>;
};

// Keeps the page state between calls of the component, without a DOM.
function renderPage() {
  const react = jest.requireActual<typeof import("react")>("react");
  const state: unknown[] = [];
  let index = 0;
  let effects: (() => void)[] | undefined = [];
  jest.spyOn(react, "useState").mockImplementation((initial?: unknown) => {
    const slot = index++;
    if (!(slot in state)) state[slot] = initial;
    return [state[slot], (next: unknown) => (state[slot] = typeof next === "function" ? next(state[slot]) : next)];
  });
  jest.spyOn(react, "useEffect").mockImplementation((effect) => void effects?.push(effect));
  jest.spyOn(react, "useMemo").mockImplementation((factory) => factory());
  jest.spyOn(react, "useCallback").mockImplementation((callback) => callback);
  Object.assign(globalThis, { window: { setTimeout: (run: () => void) => run() } });

  const find = (node: ReactNode, name: keyof SectionProps): SectionProps | undefined => {
    if (Array.isArray(node)) return node.map((child) => find(child, name)).find(Boolean);
    const element = node as ReactElement<SectionProps> | undefined;
    if (!element?.props) return undefined;
    if (element.props[name]) return element.props;
    return find(element.props.children, name);
  };
  return async (handler: keyof SectionProps) => {
    await new Promise(setImmediate);
    index = 0;
    const page = OrganiserCollectionHubV2Page();
    effects?.forEach((effect) => effect());
    effects = undefined;
    await new Promise(setImmediate);
    return find(page, handler)!;
  };
}

afterEach(() => {
  jest.restoreAllMocks();
  Reflect.deleteProperty(globalThis, "window");
});

it("saves only the membership changes of the organiser and shows what is stored", async () => {
  mockStored = {
    organiserId: "organiser",
    isPrivate: false,
    eventIds: ["kept", "unticked"],
    recurringEventTemplateIds: ["series"],
  };
  const render = renderPage();
  await render("onOpenEvents");
  (await render("onOpenEvents")).onOpenEvents();
  await (await render("onSaveMembership")).onOpenAdd("events");

  // The nightly job adds a session after the page loaded.
  mockUpdate({ eventIds: { union: ["nightly"] } });

  (await render("onSaveMembership")).onToggleEvent("unticked");
  (await render("onSaveMembership")).onToggleEvent("ticked");
  const dialog = await render("onSaveMembership");
  await dialog.onSaveMembership(Array.from(dialog.selectedEventIds), Array.from(dialog.selectedTemplateIds));

  expect(mockStored.eventIds).toEqual(["kept", "nightly", "ticked"]);
  expect(mockStored.recurringEventTemplateIds).toEqual(["series"]);
  const shown = (await render("onSaveMembership")).events.map((event) => event.eventId);
  expect(shown.sort()).toEqual(["kept", "nightly", "ticked"]);
});
