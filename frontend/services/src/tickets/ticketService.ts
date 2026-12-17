import { EventId, EventMetadata, TicketId } from "@/interfaces/EventTypes";
import { Order } from "@/interfaces/OrderTypes";
import { EMPTY_TICKET, Ticket, TicketsCollectionPath } from "@/interfaces/TicketTypes";
import { Logger } from "@/observability/logger";
import { db } from "@/services/src/firebase";
import { findEventMetadataDocRefByEventId } from "@/services/src/events/eventsMetadata/eventsMetadataUtils/getEventsMetadataUtils";
import { getOrdersByIdsIfPresent } from "@/services/src/tickets/orderService";
import { doc, getDoc, Timestamp } from "firebase/firestore";

const ticketServiceLogger = new Logger("ticketServiceLogger");

function ticketFromDoc(ticketId: TicketId, data: Ticket): Ticket {
  return { ...EMPTY_TICKET, ...data, ticketId };
}

export async function getTicketById(ticketId: TicketId): Promise<Ticket> {
  ticketServiceLogger.info(`getTicketById, ${ticketId}`);
  try {
    const ticket = await getDoc(doc(db, TicketsCollectionPath, ticketId));
    if (!ticket.exists()) {
      ticketServiceLogger.error(`getTicketById, ticket not found, ${ticketId}`);
      throw new Error(`Ticket not found, ${ticketId}`);
    }
    return ticketFromDoc(ticketId, ticket.data() as Ticket);
  } catch (error) {
    ticketServiceLogger.error(`getTicketById ${error}`);
    throw error;
  }
}

async function queryTicketsByIds(ticketIds: TicketId[]): Promise<Ticket[]> {
  const uniqueIds = [...new Set(ticketIds)];
  const snapshots = await Promise.all(
    uniqueIds.map((ticketId) => getDoc(doc(db, TicketsCollectionPath, ticketId)))
  );
  const tickets: Ticket[] = [];
  snapshots.forEach((snapshot) => {
    if (snapshot.exists()) {
      tickets.push(ticketFromDoc(snapshot.id as TicketId, snapshot.data() as Ticket));
    }
  });
  return tickets;
}

export async function getTicketsByIds(ticketIds: TicketId[]): Promise<Ticket[]> {
  ticketServiceLogger.info(`getTicketsByIds, ${ticketIds.length}`);
  try {
    const uniqueIds = [...new Set(ticketIds)];
    const tickets = await queryTicketsByIds(uniqueIds);
    const byId = new Map(tickets.map((ticket) => [ticket.ticketId, ticket]));
    return ticketIds.map((ticketId) => {
      const ticket = byId.get(ticketId);
      if (!ticket) {
        ticketServiceLogger.error(`getTicketById, ticket not found, ${ticketId}`);
        throw new Error(`Ticket not found, ${ticketId}`);
      }
      return ticket;
    });
  } catch (error) {
    ticketServiceLogger.error(`getTicketsByIds ${error}`);
    throw error;
  }
}

/**
 * Orders and tickets bought on/after `since` for the given events. Reads each event's metadata,
 * then fetches orders and tickets by ID, so no collection scan is needed.
 */
export async function getOrganiserRecentTicketsAndOrders(
  eventIds: EventId[],
  since: Timestamp
): Promise<{ tickets: Ticket[]; orders: Order[] }> {
  ticketServiceLogger.info(
    `getOrganiserRecentTicketsAndOrders, events=${eventIds.length}, since=${since.seconds}`
  );
  try {
    const orderIdsByEvent = await Promise.all(
      [...new Set(eventIds)].map(async (eventId) => {
        const metadata = await getDoc(findEventMetadataDocRefByEventId(eventId));
        if (!metadata.exists()) {
          ticketServiceLogger.warn(`Skipping event with missing metadata: ${eventId}`);
          return [];
        }
        return (metadata.data() as EventMetadata).orderIds ?? [];
      })
    );
    const orderIds = [...new Set(orderIdsByEvent.flat())];
    const allOrders = await getOrdersByIdsIfPresent(orderIds);
    const orders = allOrders.filter((order) => order.datePurchased.seconds >= since.seconds);
    const ticketIds = [...new Set(orders.flatMap((order) => order.tickets))];
    const tickets = await queryTicketsByIds(ticketIds);
    return { tickets, orders };
  } catch (error) {
    ticketServiceLogger.error(`getOrganiserRecentTicketsAndOrders ${error}`);
    throw error;
  }
}
