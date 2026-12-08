package com.functions.stripe.services;

import static com.functions.stripe.services.WebhookService.initializeEventMetadata;
import static com.functions.stripe.services.WebhookService.resolveOrderAndTicketStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.functions.events.models.EventData;
import com.functions.events.models.EventMetadata;
import com.functions.events.models.ResolvedEventTicketType;
import com.functions.events.services.EventTicketTypeService;
import com.functions.firebase.services.FirebaseService;
import com.functions.firebase.services.FirebaseService.CollectionPaths;
import com.functions.fulfilment.models.PaymentProvider;
import com.functions.fulfilment.models.fulfilmentEntities.FormsFulfilmentEntity;
import com.functions.fulfilment.models.fulfilmentEntities.FulfilmentEntity;
import com.functions.fulfilment.models.fulfilmentSession.BookingApprovalFulfilmentSession;
import com.functions.fulfilment.models.fulfilmentSession.CheckoutFulfilmentSession;
import com.functions.fulfilment.models.fulfilmentSession.FulfilmentSession;
import com.functions.fulfilment.models.fulfilmentSession.PyngCheckoutFulfilmentSession;
import com.functions.tickets.models.Order;
import com.functions.tickets.models.OrderAndTicketStatus;
import com.functions.tickets.models.Ticket;
import com.google.api.core.ApiFuture;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Transaction;

/**
 * Creates tickets and an order for a completed event purchase.
 */
public class EventTicketPurchaseService {
    private static final Logger logger = LoggerFactory.getLogger(EventTicketPurchaseService.class);

    private EventTicketPurchaseService() {
    }

    /**
     * Loads a fulfilment session on a best-effort basis inside the purchase transaction.
     * Returns null if the session is missing or cannot be read.
     */
    private static FulfilmentSession loadFulfilmentSession(
            Transaction transaction, String fulfilmentSessionId) {
        if (fulfilmentSessionId == null || fulfilmentSessionId.isEmpty()) {
            return null;
        }
        try {
            Firestore db = FirebaseService.getFirestore();
            DocumentReference fulfilmentSessionRef = db.collection(CollectionPaths.FULFILMENT_SESSIONS_ROOT_PATH)
                .document(fulfilmentSessionId);
            DocumentSnapshot fulfilmentSessionSnapshot = transaction.get(fulfilmentSessionRef).get();
            if (!fulfilmentSessionSnapshot.exists()) {
                logger.error("Fulfilment session not found: {}. Skipping session metadata.", fulfilmentSessionId);
                return null;
            }
            return FulfilmentSession.fromFirestore(fulfilmentSessionSnapshot);
        } catch (Exception e) {
            logger.warn("Failed to retrieve fulfilment session {}: {}. Continuing without session metadata.",
                    fulfilmentSessionId, e.getMessage());
            return null;
        }
    }

    private static long extractSessionDiscount(FulfilmentSession session) {
        Integer discount = null;
        if (session instanceof CheckoutFulfilmentSession checkout) {
            discount = checkout.getDiscount();
        } else if (session instanceof BookingApprovalFulfilmentSession booking) {
            discount = booking.getDiscount();
        } else if (session instanceof PyngCheckoutFulfilmentSession pyng) {
            discount = pyng.getDiscount();
        }
        return discount != null && discount > 0 ? discount.longValue() : 0L;
    }

    private static Long extractSessionOriginalPrice(FulfilmentSession session) {
        Integer price = null;
        if (session instanceof CheckoutFulfilmentSession checkout) {
            price = checkout.getPrice();
        } else if (session instanceof BookingApprovalFulfilmentSession booking) {
            price = booking.getPrice();
        } else if (session instanceof PyngCheckoutFulfilmentSession pyng) {
            price = pyng.getPrice();
        }
        return price != null ? price.longValue() : null;
    }

    static List<String> extractFormResponseIds(FulfilmentSession fulfilmentSession) {

        List<String> formResponseIds = new ArrayList<>();
        if (fulfilmentSession == null
                || fulfilmentSession.getFulfilmentEntityMap() == null
                || fulfilmentSession.getFulfilmentEntityMap().isEmpty()) {
            return formResponseIds;
        }

        Map<String, FulfilmentEntity> fulfilmentEntityMap = fulfilmentSession.getFulfilmentEntityMap();
        List<String> fulfilmentEntityIds = fulfilmentSession.getFulfilmentEntityIds();
        if (fulfilmentEntityIds != null && !fulfilmentEntityIds.isEmpty()) {
            for (String fulfilmentEntityId : fulfilmentEntityIds) {
                appendFormResponseId(formResponseIds, fulfilmentEntityMap.get(fulfilmentEntityId));
            }
            return formResponseIds;
        }

        for (FulfilmentEntity fulfilmentEntity : fulfilmentEntityMap.values()) {
            appendFormResponseId(formResponseIds, fulfilmentEntity);
        }

        return formResponseIds;
    }

    private static void appendFormResponseId(List<String> formResponseIds, FulfilmentEntity fulfilmentEntity) {
        if (!(fulfilmentEntity instanceof FormsFulfilmentEntity formsFulfilmentEntity)) {
            return;
        }

        String formResponseId = formsFulfilmentEntity.getFormResponseId();
        if (formResponseId != null && !formResponseId.isEmpty()) {
            formResponseIds.add(formResponseId);
        }
    }

    /**
     * Creates tickets and an order for one completed purchase and updates event metadata in memory.
     * The caller writes that document once, after adding its own idempotency key.
     * A null fee, discount, phone, or payment intent is stored as zero or absent.
     * A null capture method is approved.
     * paymentProvider is stored on the order and each ticket. A null provider is left unset.
     *
     * @return the purchase, or null when the event does not exist
     */
    public static MintedPurchase fulfillCompletedEventTicketPurchase(
            Transaction transaction,
            String eventId,
            boolean isPrivate,
            int quantity,
            long unitPriceCents,
            String eventTicketTypeId,
            String customerEmail,
            String fullName,
            String fulfilmentSessionId,
            String phoneNumber,
            Long applicationFees,
            Long discounts,
            String paymentIntentId,
            String captureMethod,
            PaymentProvider paymentProvider) throws Exception {

        Firestore db = FirebaseService.getFirestore();
        String privacyPath = isPrivate ? CollectionPaths.PRIVATE : CollectionPaths.PUBLIC;
        DocumentReference eventRef = db.collection(CollectionPaths.EVENTS)
            .document(CollectionPaths.ACTIVE)
            .collection(privacyPath)
            .document(eventId);
        DocumentReference eventMetadataRef = db.collection(CollectionPaths.EVENTS_METADATA).document(eventId);

        // Load fulfilment session once for form responses and promo discount audit data
        FulfilmentSession fulfilmentSession = loadFulfilmentSession(transaction, fulfilmentSessionId);
        List<String> formResponseIds = extractFormResponseIds(fulfilmentSession);
        long sessionPromoDiscount = extractSessionDiscount(fulfilmentSession);
        Long sessionOriginalPrice = extractSessionOriginalPrice(fulfilmentSession);

        // Read event data
        ApiFuture<DocumentSnapshot> eventFuture = transaction.get(eventRef);
        DocumentSnapshot eventSnapshot = eventFuture.get();

        if (!eventSnapshot.exists()) {
            logger.error("Unable to find event provided in datastore to fulfill purchase. eventId={}, isPrivate={}",
                        eventId, isPrivate);
            return null;
        }

        EventData event = eventSnapshot.toObject(EventData.class);
        if (event == null) {
            logger.error("Event data is null for eventId={}", eventId);
            return null;
        }
        event.setEventId(eventId);

        ResolvedEventTicketType ticketType = EventTicketTypeService.resolveById(event, eventTicketTypeId);

        // Read event metadata
        ApiFuture<DocumentSnapshot> metadataFuture = transaction.get(eventMetadataRef);
        DocumentSnapshot maybeEventMetadata = metadataFuture.get();

        EventMetadata existingEventMetadata = maybeEventMetadata.exists()
                ? maybeEventMetadata.toObject(EventMetadata.class)
                : null;
        EventMetadata eventMetadata = initializeEventMetadata(existingEventMetadata, event.getOrganiserId());

        // Create order and tickets
        Timestamp purchaseTime = Timestamp.now();
        DocumentReference orderRef = db.collection(CollectionPaths.ORDERS).document();

        long fees = applicationFees == null ? 0L : applicationFees;
        long discountAmount = discounts == null ? 0L : discounts;
        long effectiveUnitPriceCents = unitPriceCents;
        // Stripe passes discounted line item unitAmount and Stripe coupon discounts; combine with
        // the SportsHub promo discount from the fulfilment session so tickets and orders keep full audit totals.
        if (paymentProvider == PaymentProvider.STRIPE && sessionPromoDiscount > 0) {
            discountAmount += sessionPromoDiscount;
            if (sessionOriginalPrice != null) {
                effectiveUnitPriceCents = sessionOriginalPrice;
            }
        }

        // Resolve status based on capture method
        OrderAndTicketStatus status = resolveOrderAndTicketStatus(captureMethod);
        // completeTicketCount is used by dashboards (EventDrilldownStatBanner, AttendeeService,
        // ReservedSlotService) so it is kept up to date; purchaserMap is deprecated and no
        // longer written.
        eventMetadata.setCompleteTicketCount(eventMetadata.getCompleteTicketCount() + quantity);
        logger.info("Incremented completeTicketCount for event {}. email={}, name={}",
                eventId, customerEmail, fullName);

        List<String> ticketIds = new ArrayList<>();

        // Create tickets
        for (int i = 0; i < quantity; i++) {
            DocumentReference ticketRef = db.collection(CollectionPaths.TICKETS).document();

            // Associate form response ID with ticket if available
            String formResponseId = null;
            if (formResponseIds != null && i < formResponseIds.size()) {
                formResponseId = formResponseIds.get(i);
            }

            Ticket ticket = new Ticket();
            ticket.setEventId(eventId);
            ticket.setOrderId(orderRef.getId());
            ticket.setPrice(effectiveUnitPriceCents);
            ticket.setPurchaseDate(purchaseTime);
            ticket.setStatus(status);
            ticket.setPaymentProvider(paymentProvider);
            ticket.setFormResponseId(formResponseId);
            EventTicketTypeService.stampTicket(ticket, ticketType);

            transaction.create(ticketRef, ticket);
            ticketIds.add(ticketRef.getId());
        }

        // Create order
        Order order = new Order();
        order.setOrderId(orderRef.getId());
        order.setDatePurchased(purchaseTime);
        order.setEmail(customerEmail);
        order.setFullName(fullName);
        order.setPhone(phoneNumber);
        order.setApplicationFees(fees);
        order.setDiscounts(discountAmount);
        order.setTickets(ticketIds);
        order.setStripePaymentIntentId(paymentIntentId);
        order.setPaymentProvider(paymentProvider);
        order.setStatus(status);

        transaction.set(orderRef, order);

        List<String> orderIds = eventMetadata.getOrderIds();
        if (orderIds != null && !orderIds.contains(orderRef.getId())) {
            orderIds.add(orderRef.getId());
        }

        return new MintedPurchase(orderRef.getId(), eventMetadata, eventMetadataRef);
    }

    public record MintedPurchase(
            String orderId,
            EventMetadata eventMetadata,
            DocumentReference eventMetadataRef) {
    }
}
