package com.functions.stripe.services;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.functions.emails.EmailService;
import com.functions.events.models.EventData;
import com.functions.events.models.EventMetadata;
import com.functions.events.models.ResolvedEventTicketType;
import com.functions.events.repositories.EventTicketTypeRepository;
import com.functions.events.repositories.EventsRepository;
import com.functions.events.services.EventTicketTypeService;
import com.functions.firebase.services.FirebaseService.CollectionPaths;
import com.functions.firebase.services.FirebaseService;
import com.functions.fulfilment.repositories.FulfilmentSessionRepository;
import com.functions.tickets.models.Order;
import com.functions.tickets.models.OrderAndTicketStatus;
import com.functions.tickets.models.Ticket;
import com.functions.tickets.repositories.OrdersRepository;
import com.functions.tickets.repositories.TicketsRepository;
import com.functions.utils.TimeUtils;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Transaction;

/**
 * Service class for handling Stripe webhook processing.
 */
public class WebhookService {
    private static final Logger logger = LoggerFactory.getLogger(WebhookService.class);

    private enum PaymentIntentCancellationTransactionResult {
        PROCESSED,
        ALREADY_PROCESSED
    }

    /**
     * Checks if a payment intent cancellation webhook has already been processed.
     *
     * @param transaction The Firestore transaction
     * @param paymentIntentId The Stripe payment intent ID
     * @param eventId The event ID
     * @return true if already processed, false otherwise
     */
    private static boolean checkIfPaymentIntentHasBeenProcessedAlready(
            Transaction transaction, String paymentIntentId, String eventId) throws Exception {

        Firestore db = FirebaseService.getFirestore();
        DocumentReference eventMetadataRef = db.collection(CollectionPaths.EVENTS_METADATA).document(eventId);
        DocumentSnapshot eventMetadataSnapshot = transaction.get(eventMetadataRef).get();

        if (!eventMetadataSnapshot.exists()) {
            logger.error("Unable to find event metadata in datastore. eventId={}", eventId);
            return false;
        }

        EventMetadata eventMetadata = eventMetadataSnapshot.toObject(EventMetadata.class);
        if (eventMetadata == null) {
            return false;
        }

        List<String> completedPaymentIntents = eventMetadata.getCompletedStripePaymentIntentIds();
        if (completedPaymentIntents == null) {
            return false;
        }

        return completedPaymentIntents.contains(paymentIntentId);
    }

    static EventMetadata initializeEventMetadata(EventMetadata eventMetadata, String organiserId) {
        EventMetadata resolvedMetadata = eventMetadata != null ? eventMetadata : new EventMetadata();

        if (resolvedMetadata.getOrganiserId() == null || resolvedMetadata.getOrganiserId().isBlank()) {
            resolvedMetadata.setOrganiserId(organiserId);
        }
        if (resolvedMetadata.getPurchaserMap() == null) {
            resolvedMetadata.setPurchaserMap(new HashMap<>());
        }
        if (resolvedMetadata.getCompleteTicketCount() == null) {
            resolvedMetadata.setCompleteTicketCount(0);
        }
        if (resolvedMetadata.getCompletedStripeCheckoutSessionIds() == null) {
            resolvedMetadata.setCompletedStripeCheckoutSessionIds(new ArrayList<>());
        }
        if (resolvedMetadata.getCompletedStripePaymentIntentIds() == null) {
            resolvedMetadata.setCompletedStripePaymentIntentIds(new ArrayList<>());
        }
        if (resolvedMetadata.getOrderIds() == null) {
            resolvedMetadata.setOrderIds(new ArrayList<>());
        }

        return resolvedMetadata;
    }

    private static void appendUniqueValue(List<String> values, String value) {
        if (values == null || value == null || value.isBlank()) {
            return;
        }
        if (!values.contains(value)) {
            values.add(value);
        }
    }

    private static EventMetadata getOrInitializeEventMetadata(
            Transaction transaction,
            DocumentReference eventMetadataRef,
            String organiserId) throws Exception {

        DocumentSnapshot metadataSnapshot = transaction.get(eventMetadataRef).get();
        EventMetadata existingEventMetadata = metadataSnapshot.exists()
                ? metadataSnapshot.toObject(EventMetadata.class)
                : null;
        return initializeEventMetadata(existingEventMetadata, organiserId);
    }
    
    private static String resolveEventTicketTypeIdFromTickets(List<Ticket> tickets) {
        if (tickets == null || tickets.isEmpty()) {
            throw new IllegalArgumentException("Cannot resolve eventTicketTypeId from empty ticket list");
        }
        for (Ticket ticket : tickets) {
            if (ticket != null && ticket.getEventTicketTypeId() != null && !ticket.getEventTicketTypeId().isBlank()) {
                return ticket.getEventTicketTypeId();
            }
        }
        throw new IllegalArgumentException("Tickets are missing eventTicketTypeId");
    }

    private static void restockTickets(
            Transaction transaction,
            DocumentReference eventRef,
            String eventId,
            int ticketCount,
            String eventTicketTypeId) throws Exception {

        DocumentSnapshot eventSnapshot = transaction.get(eventRef).get();
        if (!eventSnapshot.exists()) {
            throw new IllegalStateException("Event does not exist for restock. eventId=" + eventId);
        }

        EventData eventData = eventSnapshot.toObject(EventData.class);
        if (eventData == null) {
            throw new IllegalStateException("Event data is null for restock. eventId=" + eventId);
        }
        eventData.setEventId(eventId);

        if (eventTicketTypeId == null || eventTicketTypeId.isBlank()) {
            throw new IllegalArgumentException("eventTicketTypeId is required for restock. eventId=" + eventId);
        }

        ResolvedEventTicketType ticketType = EventTicketTypeService.resolveById(eventData, eventTicketTypeId);
        EventTicketTypeRepository.incrementVacancy(transaction, eventRef, ticketType, ticketCount);
    }

    private static void updateTicketsStatusToRejected(
            Transaction transaction,
            List<String> ticketIds) {

        Firestore db = FirebaseService.getFirestore();
        for (String ticketId : ticketIds) {
            DocumentReference ticketRef = db.collection(CollectionPaths.TICKETS).document(ticketId);
            transaction.update(ticketRef, "status", OrderAndTicketStatus.REJECTED.name());
            logger.info("Updated ticket {} status to REJECTED", ticketId);
        }
    }

    private static void updateOrderStatusToRejected(
            Transaction transaction,
            String orderId) {

        Firestore db = FirebaseService.getFirestore();
        DocumentReference orderRef = db.collection(CollectionPaths.ORDERS).document(orderId);
        transaction.update(orderRef, "status", OrderAndTicketStatus.REJECTED.name());
        logger.info("Updated order {} status to REJECTED", orderId);
    }

    /**
     * Handles payment intent cancellation side effects within a transaction.
     */
    private static void handlePaymentIntentCancellation(
            Transaction transaction,
            String paymentIntentId,
            String eventId,
            String organiserId,
            String orderId,
            List<String> ticketIds) throws Exception {

        Firestore db = FirebaseService.getFirestore();
        DocumentReference eventRef = EventsRepository.getEventDocumentReferenceInTransaction(eventId, transaction);
        DocumentReference eventMetadataRef = db.collection(CollectionPaths.EVENTS_METADATA).document(eventId);
        EventMetadata eventMetadata = getOrInitializeEventMetadata(transaction, eventMetadataRef, organiserId);
        Order order = OrdersRepository.getOrderById(orderId, Optional.of(transaction))
                .orElseThrow(() -> new IllegalStateException("Order not found for payment intent cancellation: " + orderId));
        List<Ticket> tickets = TicketsRepository.getTicketsByIds(ticketIds, Optional.of(transaction));
        if (tickets.size() != ticketIds.size()) {
            throw new IllegalStateException(String.format(
                    "Expected %d tickets for order %s but found %d",
                    ticketIds.size(),
                    orderId,
                    tickets.size()));
        }

        // purchaserMap is deprecated — only decrement completeTicketCount.
        int canceledTicketCount = tickets.size();
        int currentCount = eventMetadata.getCompleteTicketCount() != null ? eventMetadata.getCompleteTicketCount() : 0;
        eventMetadata.setCompleteTicketCount(Math.max(0, currentCount - canceledTicketCount));

        restockTickets(transaction, eventRef, eventId, tickets.size(),
                resolveEventTicketTypeIdFromTickets(tickets));
        updateTicketsStatusToRejected(transaction, ticketIds);
        updateOrderStatusToRejected(transaction, orderId);

        appendUniqueValue(eventMetadata.getCompletedStripePaymentIntentIds(), paymentIntentId);
        transaction.set(eventMetadataRef, eventMetadata);
        logger.info("Added payment intent {} to completedStripePaymentIntentIds for event {}",
                paymentIntentId, eventId);
    }


    /**
     * Handles payment_intent.canceled webhook workflow:
     * - Restock tickets
     * - Mark order/tickets as REJECTED
     * - Record payment intent idempotency marker
     * - Send cancellation email (best effort)
     *
     * @param paymentIntentId Stripe payment intent ID
     * @return true if webhook should be considered successfully processed
     */
    public static boolean fulfilmentWorkflowOnPaymentIntentCanceled(String paymentIntentId) {
        return fulfilmentWorkflowOnPaymentIntentCanceled(paymentIntentId, null);
    }

    public static boolean fulfilmentWorkflowOnPaymentIntentCanceled(String paymentIntentId, String sessionId) {
        try {
            // A live checkout can still create the order. Ask Stripe to retry after the processor commits.
            if (sessionId != null && !sessionId.isBlank()
                    && FulfilmentSessionRepository.getFulfilmentSession(sessionId, Optional.empty()).isPresent()) {
                logger.info("Deferring cancellation {} until session {} is archived", paymentIntentId, sessionId);
                return false;
            }
            Optional<Order> maybeOrder = OrdersRepository.getOrderByStripePaymentIntentId(paymentIntentId);
            if (maybeOrder.isEmpty()) {
                logger.warn("No order found with payment intent ID: {}", paymentIntentId);
                return true;
            }

            Order order = maybeOrder.get();
            String orderId = order.getOrderId();
            List<String> ticketIds = order.getTickets() != null ? order.getTickets() : new ArrayList<>();
            if (orderId == null || orderId.isBlank()) {
                logger.error("Order data incomplete for payment intent {}: orderId missing", paymentIntentId);
                return false;
            }
            if (ticketIds.isEmpty()) {
                logger.error("Order {} has no tickets for payment intent {}", orderId, paymentIntentId);
                return false;
            }

            Optional<Ticket> maybeFirstTicket = TicketsRepository.getTicketById(ticketIds.get(0));
            if (maybeFirstTicket.isEmpty()) {
                logger.error("First ticket {} not found for order {}", ticketIds.get(0), orderId);
                return false;
            }

            Ticket firstTicket = maybeFirstTicket.get();
            String eventId = firstTicket.getEventId();
            if (eventId == null || eventId.isBlank()) {
                logger.error("Event ID not found in ticket {} for order {}", ticketIds.get(0), orderId);
                return false;
            }

            Optional<EventData> maybeEvent = EventsRepository.getEventById(eventId);
            if (maybeEvent.isEmpty()) {
                logger.error("Event {} not found in Active or InActive Private or Public collections", eventId);
                return false;
            }
            EventData event = maybeEvent.get();
            String organiserId = event.getOrganiserId();

            PaymentIntentCancellationTransactionResult transactionResult =
                    FirebaseService.createFirestoreTransaction(transaction -> {
                        try {
                            if (checkIfPaymentIntentHasBeenProcessedAlready(transaction, paymentIntentId, eventId)) {
                                logger.info("Payment intent {} has already been processed. Returning early.",
                                        paymentIntentId);
                                return PaymentIntentCancellationTransactionResult.ALREADY_PROCESSED;
                            }

                            handlePaymentIntentCancellation(
                                    transaction,
                                    paymentIntentId,
                                    eventId,
                                    organiserId,
                                    orderId,
                                    ticketIds);

                            return PaymentIntentCancellationTransactionResult.PROCESSED;
                        } catch (Exception e) {
                            logger.error("Error in payment intent cancellation transaction for {}: {}",
                                    paymentIntentId, e.getMessage(), e);
                            throw new RuntimeException("Transaction failed", e);
                        }
                    });

            if (transactionResult == PaymentIntentCancellationTransactionResult.ALREADY_PROCESSED) {
                return true;
            }

            String eventName = "Event";
            String resolvedName = event.getName();
            if (resolvedName != null && !resolvedName.isBlank()) {
                eventName = resolvedName;
            }

            String email = order.getEmail();
            if (email != null && !email.isBlank()) {
                String startDate = formatTimestampOrEmpty(event.getStartDate());
                String endDate = formatTimestampOrEmpty(event.getEndDate());
                String location = Optional.ofNullable(event.getLocation()).orElse("");
                boolean emailSent = EmailService.sendRejectBookingEmail(
                        email,
                        order.getFullName(),
                        eventName,
                        organiserId,
                        orderId,
                        ticketIds.size(),
                        startDate,
                        endDate,
                        location);
                if (!emailSent) {
                    logger.warn("Was unable to send reject booking email to {}. orderId={}",
                            email, orderId);
                }
            } else {
                logger.warn("No email found in order to send reject booking email. orderId={}", orderId);
            }

            logger.info("Successfully handled payment_intent.canceled webhook event. paymentIntentId={}, orderId={}",
                    paymentIntentId, orderId);
            return true;
        } catch (Exception e) {
            logger.error("Error processing payment_intent.canceled workflow for {}: {}",
                    paymentIntentId, e.getMessage(), e);
            return false;
        }
    }

    private static String formatTimestampOrEmpty(com.google.cloud.Timestamp timestamp) {
        if (timestamp == null) {
            return "";
        }
        return TimeUtils.formatTimestampForEmail(timestamp);
    }
}
