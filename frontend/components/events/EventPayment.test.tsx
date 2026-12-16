import { EventTicketTypeId } from "@/interfaces/EventTicketTypeTypes";
import { EmptyEventData, EventData } from "@/interfaces/EventTypes";
import { PromoAmountType, PromoId, PromoType } from "@/interfaces/PromoTypes";
import { Timestamp } from "firebase/firestore";
import { renderToStaticMarkup } from "react-dom/server";
import EventPayment from "./EventPayment";
import { useEventTicketTypeCheckout } from "./useEventTicketTypeCheckout";

jest.mock("@/services/src/fulfilment/fulfilmentUtils/fulfilmentUtils", () => ({
  getStoredFulfilmentSessionId: () => null,
}));
jest.mock("@/services/featureFlags", () => ({ isBookingMaintenanceActive: () => false }));
jest.mock("@/services/src/waitlist/waitlistService", () => ({ WAITLIST_ENABLED: true }));
jest.mock(
  "@/components/waitlist/JoinWaitlistButton",
  () =>
    function JoinWaitlistButton() {
      return <button>Join Waitlist</button>;
    }
);
jest.mock(
  "./BookingButton",
  () =>
    function BookingButton() {
      return <button>Book Now</button>;
    }
);
jest.mock(
  "./ContactEventButton",
  () =>
    function ContactEventButton() {
      return <button>Contact Now</button>;
    }
);

const future = Timestamp.fromMillis(Date.now() + 86400000);
const ticket = { id: "paid" as EventTicketTypeId, name: "General Admission", price: 2000, capacity: 10, vacancy: 3 };
const free = { ...ticket, id: "free" as EventTicketTypeId, name: "Members", price: 0 };
const promo = {
  promoId: "promo" as PromoId,
  organiserId: EmptyEventData.organiserId,
  name: "Discount",
  amountType: PromoAmountType.FLAT,
  amount: 500,
};

function Bar({ overrides }: { overrides: Partial<EventData> }) {
  const event = {
    ...EmptyEventData,
    paymentsActive: true,
    registrationDeadline: future,
    endDate: future,
    vacancy: 6,
    eventTicketTypes: { [ticket.id]: ticket, [free.id]: free },
    ...overrides,
  };
  const checkout = useEventTicketTypeCheckout(event);
  return (
    <EventPayment
      event={event}
      setLoading={jest.fn()}
      ticketCheckout={checkout}
      promosByTicketType={{
        [ticket.id]: [
          { ...promo, type: PromoType.EARLY_BIRD, endsAt: future.toDate().toISOString() },
          { ...promo, type: PromoType.GROUP_DEAL, groupSize: 2 },
        ],
      }}
    />
  );
}

function renderBar(overrides: Partial<EventData> = {}) {
  return renderToStaticMarkup(<Bar overrides={overrides} />);
}

it("shows ticket types, discounts and limited quantities without revealing hidden vacancy", () => {
  const html = renderBar({ hideVacancy: true, maxTicketsPerTransaction: 2 });
  for (const text of [
    "General Admission",
    "Ticket type",
    "$15.00",
    "$20.00",
    "Early bird",
    "Buy 2, save $5",
    "Add one ticket",
    "Book Now",
  ]) {
    expect(html).toContain(text);
  }
  expect(html).not.toContain("<select");
  expect(html).not.toContain("3 left");
  const single = renderBar({ maxTicketsPerTransaction: 1 });
  expect(single).toMatch(/<button[^>]*aria-label="Add one ticket"[^>]*disabled=/);
  expect(html).not.toMatch(/<button[^>]*aria-label="Add one ticket"[^>]*disabled=/);
});

it("keeps free bookings and uses the available type when another sells out", () => {
  const html = renderBar({ eventTicketTypes: { [ticket.id]: { ...ticket, vacancy: 0 }, [free.id]: free } });
  expect(html).toContain("Free");
  expect(html).toContain("Add one booking");
  expect(html).toContain("Members");
  expect(html).not.toContain("Buy 2");
});

it("keeps waitlist, closed, sold out and external registration actions separate", () => {
  const sold = { vacancy: 0, eventTicketTypes: {} };
  expect(renderBar(sold)).toContain("Join Waitlist");
  expect(renderBar({ ...sold, waitlistEnabled: false })).toContain("Sold Out");
  expect(renderBar({ paused: true })).toContain("Registration Closed");
  expect(renderBar({ paymentsActive: false })).toContain("Contact Now");
});
