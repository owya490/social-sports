import { ReactElement } from "react";
import CreateEvent from "@/app/(footer)/event/create/page";
import { createEventInitialData } from "@/components/events/create/createEventFormTypes";
import { createRecurrenceTemplate } from "@/services/src/recurringEvents/recurringEventsService";

const push = jest.fn();
jest.mock("@/components/loading/Loading", () => () => null);
jest.mock("@/config/SportsConfig", () => ({ SPORTS_CONFIG: { volleyball: { value: "volleyball" } } }));
jest.mock("next/navigation", () => ({ useRouter: () => ({ push: (path: string) => push(path) }) }));
jest.mock("@/components/events/create/CreateEventWorkbench", () => ({ CreateEventWorkbench: () => null }));
jest.mock("@/components/utility/UserContext", () => ({ useUser: () => ({ user: { userId: "organiser" } }) }));
jest.mock("@/observability/logger", () => ({ Logger: jest.fn(() => ({ error: jest.fn(), info: jest.fn() })) }));
jest.mock("@/services/src/events/eventsService", () => ({ createEvent: jest.fn() }));
jest.mock("@/services/src/organiser/organiserEventsService", () => ({ bustOrganiserEventsCache: jest.fn() }));
jest.mock("@/services/src/images/imageService", () => ({ getImageAndThumbnailUrlsWithDefaults: () => ["", ""] }));
jest.mock("@/services/src/loops/loopsService", () => ({ sendEmailOnCreateEventV2: jest.fn() }));
jest.mock("@/services/src/recurringEvents/recurringEventsService", () => ({ createRecurrenceTemplate: jest.fn() }));

afterEach(() => {
  jest.restoreAllMocks();
  Reflect.deleteProperty(globalThis, "document");
  Reflect.deleteProperty(globalThis, "window");
});

it("reuses the series and ticket IDs when the organiser retries a failed create", async () => {
  const react = jest.requireActual<typeof import("react")>("react");
  const ref = { current: undefined };
  const form = { ...createEventInitialData(), location: "Sydney NSW" };
  form.newRecurrenceData = { ...form.newRecurrenceData, recurrenceEnabled: true };
  jest.spyOn(react, "useRef").mockReturnValue(ref);
  jest.spyOn(react, "useEffect").mockImplementation(() => {});
  jest.spyOn(react, "useState").mockImplementation((initial?: unknown) =>
    [typeof initial === "function" ? form : initial, jest.fn()]);
  Object.assign(globalThis, { document: { querySelector: () => null }, window: { scrollTo: jest.fn() } });
  jest.mocked(createRecurrenceTemplate).mockRejectedValueOnce(new Error("offline"))
    .mockResolvedValueOnce({ schedule: { dates: { "2099-03-06": { eventId: null } } } } as never);

  const page = CreateEvent() as ReactElement<{ children: ReactElement }>;
  const { onSubmit } = page.props.children.props;
  await onSubmit({ preventDefault: jest.fn() });
  expect(push).not.toHaveBeenCalled();
  await onSubmit({ preventDefault: jest.fn() });

  const [first, second] = jest.mocked(createRecurrenceTemplate).mock.calls;
  expect(second[0]).toBe(first[0]);
  expect(Object.keys(second[1].eventTicketTypes!)).toEqual(Object.keys(first[1].eventTicketTypes!));
});
