import { ComponentProps } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { updateEventById } from "@/services/src/events/eventsService";
import { AddEventPromoDialog } from "./AddEventPromoDialog";
import { EventHubPromosEditor } from "./EventHubPromosEditor";
import { EventHubGhostButton } from "./EventHubStage";

jest.mock("firebase/firestore", () => ({
  arrayRemove: (...values: unknown[]) => ({ arrayRemove: values }),
  arrayUnion: (...values: unknown[]) => ({ arrayUnion: values }),
}));
jest.mock("./AddEventPromoDialog", () => ({ AddEventPromoDialog: jest.fn(() => null) }));
jest.mock("./EventHubStage", () => ({ EventHubGhostButton: jest.fn(() => null) }));
jest.mock("@/services/src/events/eventsService", () => ({ updateEventById: jest.fn() }));
jest.mock("@/services/src/events/eventsUtils/eventTicketTypesUtils", () => ({
  getSortedEventTicketTypes: () => [{ eventTicketTypeId: "general", eventTicketType: { name: "General" } }],
}));
jest.mock("@/services/src/organiser/organiserEventsService", () => ({ bustOrganiserEventsCache: jest.fn() }));
jest.mock("@/services/src/promos/promoFormatters", () => ({ formatPromoSummary: () => "" }));
jest.mock("@/services/src/promos/promosService", () => ({ getPromos: jest.fn() }));

beforeEach(() => jest.clearAllMocks());

const render = (props: Partial<ComponentProps<typeof EventHubPromosEditor>> = {}) =>
  renderToStaticMarkup(
    <EventHubPromosEditor
      {...({ eventId: "event-1", isActive: true, setEventPromos: jest.fn() } as unknown as ComponentProps<
        typeof EventHubPromosEditor
      >)}
      eventPromos={{ general: [{ promoId: "early" }] } as ComponentProps<typeof EventHubPromosEditor>["eventPromos"]}
      {...props}
    />
  );

const add = () => jest.mocked(AddEventPromoDialog).mock.calls[0][0].onAdd("general" as never, "group" as never);
const remove = async () => {
  // The last button is the Remove button of the only attached promo.
  jest.mocked(EventHubGhostButton).mock.calls.at(-1)![0].onClick!();
  await new Promise(setImmediate);
};

it("writes only the added promo", async () => {
  render();
  await add();

  expect(updateEventById).toHaveBeenCalledWith("event-1", {
    "eventPromos.general": { arrayUnion: [{ promoId: "group" }] },
  });
});

it("writes only the removed promo", async () => {
  render();
  await remove();

  expect(updateEventById).toHaveBeenCalledWith("event-1", {
    "eventPromos.general": { arrayRemove: [{ promoId: "early" }] },
  });
});

it("gives the whole map to a series, which checks the version", async () => {
  const onPersistEventPromos = jest.fn();
  render({ onPersistEventPromos });
  await add();

  expect(onPersistEventPromos).toHaveBeenCalledWith({ general: [{ promoId: "early" }, { promoId: "group" }] });
  expect(updateEventById).not.toHaveBeenCalled();
});
