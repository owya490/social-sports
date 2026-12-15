import { EventId } from "@/interfaces/EventTypes";
import { getOrganiserRecentTicketsAndOrders } from "@/services/src/tickets/ticketService";
import { getDoc, Timestamp } from "firebase/firestore";

jest.mock("@/services/src/firebase", () => ({ db: {} }));
jest.mock("@/services/src/events/eventsService", () => ({}));
jest.mock("@/observability/logger", () => ({
  Logger: jest.fn(() => ({ info: jest.fn(), warn: jest.fn(), error: jest.fn() })),
}));
jest.mock("firebase/firestore", () => ({
  ...jest.requireActual("firebase/firestore"),
  doc: (_db: unknown, collection: string, id: string) => ({ path: `${collection}/${id}`, id }),
  getDoc: jest.fn(),
}));

describe("getOrganiserRecentTicketsAndOrders", () => {
  const since = new Timestamp(100, 0);

  it("keeps other bookings when an event has no metadata", async () => {
    const documents = new Map<string, object>([
      ["EventsMetadata/current", { orderIds: ["order"] }],
      ["Orders/order", { datePurchased: since, tickets: ["ticket"] }],
      ["Tickets/ticket", { orderId: "order", eventId: "current" }],
    ]);
    (getDoc as jest.Mock).mockImplementation(({ path, id }) => Promise.resolve({
      id,
      exists: () => documents.has(path),
      data: () => documents.get(path),
    }));

    const result = await getOrganiserRecentTicketsAndOrders(["missing", "current"] as EventId[], since);

    expect(result.orders.map((order) => order.orderId)).toEqual(["order"]);
    expect(result.tickets.map((ticket) => ticket.ticketId)).toEqual(["ticket"]);
  });

  it("propagates failed metadata reads", async () => {
    (getDoc as jest.Mock).mockRejectedValueOnce(new Error("offline"));
    await expect(getOrganiserRecentTicketsAndOrders(["current"] as EventId[], since)).rejects.toThrow("offline");
  });
});
