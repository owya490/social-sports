import { ComponentProps } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import DeleteEventModal from "@/components/organiser/event/settings/DeleteEventModal";
import { archiveAndDeleteEvent } from "@/services/src/events/eventsService";
import { EventHubSettings } from "./EventHubSettings";

const mockPush = jest.fn();
jest.mock("next/navigation", () => ({ useRouter: () => ({ push: mockPush }) }));
jest.mock("@/components/organiser/event/settings/DeleteEventModal", () => ({
  __esModule: true,
  default: jest.fn(() => null),
}));
jest.mock("@/components/utility/UserContext", () => ({ useUser: () => ({ user: { userId: "organiser" }, auth: {} }) }));
jest.mock("@/components/organiser/v2/settings/ConnectStripeCta", () => ({ ConnectStripeCta: () => null }));
jest.mock("@/observability/logger", () => ({ Logger: jest.fn(() => ({ error: jest.fn() })) }));
jest.mock("@/services/src/events/eventsService", () => ({
  archiveAndDeleteEvent: jest.fn(),
  updateEventById: jest.fn(),
  EventDeleteError: class extends Error {},
}));
jest.mock("@/services/src/events/eventsUtils/getEventsUtils", () => ({ bustEventsLocalStorageCache: jest.fn() }));
jest.mock("@/services/src/organiser/organiserEventsService", () => ({ bustOrganiserEventsCache: jest.fn() }));
jest.mock("@/services/src/waitlist/waitlistService", () => ({ WAITLIST_ENABLED: false }));

beforeEach(() => jest.clearAllMocks());

it.each([
  ["EMAIL_INCOMPLETE", 0],
  ["DELETED", 1],
] as const)("stays on the page only while cancellation emails can be retried: %s", async (result, redirects) => {
  jest.mocked(archiveAndDeleteEvent).mockResolvedValueOnce(result);
  const props = { eventId: "event-1", eventCapacity: 10, eventPrice: 0 } as ComponentProps<typeof EventHubSettings>;
  renderToStaticMarkup(<EventHubSettings {...props} />);

  jest.mocked(DeleteEventModal).mock.calls[0][0].onConfirm();
  await new Promise(setImmediate);

  expect(mockPush).toHaveBeenCalledTimes(redirects);
});
