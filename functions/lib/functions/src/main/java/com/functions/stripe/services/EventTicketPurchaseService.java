package com.functions.stripe.services;

import static com.functions.stripe.services.WebhookService.initializeEventMetadata;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.functions.events.models.EventData;
import com.functions.events.models.EventMetadata;
import com.functions.events.models.ResolvedEventTicketType;
import com.functions.events.services.EventTicketTypeService;
import com.functions.firebase.services.FirebaseService.CollectionPaths;
import com.functions.firebase.services.FirebaseService;
import com.functions.fulfilment.models.PaymentProvider;
import com.functions.fulfilment.models.fulfilmentEntities.FormsFulfilmentEntity;
import com.functions.fulfilment.models.fulfilmentEntities.FulfilmentEntity;
import com.functions.fulfilment.models.fulfilmentSession.FulfilmentSession;
import com.functions.fulfilment.models.fulfilmentSession.StripeFulfilmentSession;
import com.functions.fulfilment.models.fulfilmentSession.StripeMetadata;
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
     */
    public static MintedPurchase fulfillCompletedEventTicketPurchase(
            Transaction transaction, FulfilmentSession session, int quantity,
            String eventTicketTypeId, PaymentProvider paymentProvider) throws Exception {
        String eventId = session.getEventData().getEventId();
        boolean isPrivate = Boolean.TRUE.equals(session.getEventData().getIsPrivate());
        String customerEmail = session.getPurchaserEmail();
        String fullName = session.getPurchaserName();
        StripeMetadata stripe = session instanceof StripeFulfilmentSession checkout
                ? Objects.requireNonNull(checkout.getStripeMetadata(), "Missing Stripe payment details")
                : null;
        Firestore db = FirebaseService.getFirestore();
        String privacyPath = isPrivate ? CollectionPaths.PRIVATE : CollectionPaths.PUBLIC;
        DocumentReference eventRef = db.collection(CollectionPaths.EVENTS)
            .document(CollectionPaths.ACTIVE)
            .collection(privacyPath)
            .document(eventId);
        DocumentReference eventMetadataRef = db.collection(CollectionPaths.EVENTS_METADATA).document(eventId);

        List<String> formResponseIds = extractFormResponseIds(session);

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

        // Stripe applies coupons to the amount left after the SPORTSHUB promo.
        long promo = session.getDiscount() == null ? 0L : session.getDiscount();
        long discountAmount = promo + (stripe == null ? 0L : stripe.getDiscountCents());
        OrderAndTicketStatus status = stripe != null && stripe.requiresApproval()
                ? OrderAndTicketStatus.PENDING : OrderAndTicketStatus.APPROVED;
        // completeTicketCount is used by dashboards (EventDrilldownStatBanner, AttendeeService,
        // ReservedSlotService) so it is kept up to date; purchaserMap is deprecated and no
        // longer written.
        eventMetadata.setCompleteTicketCount(eventMetadata.getCompleteTicketCount() + quantity);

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
            ticket.setPrice(session.getPrice().longValue());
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
        order.setPhone(stripe == null ? null : stripe.getPhoneNumber());
        order.setApplicationFees(stripe == null ? 0L : stripe.getShippingCents());
        order.setDiscounts(discountAmount);
        order.setTickets(ticketIds);
        order.setStripePaymentIntentId(stripe == null ? null : stripe.getPaymentIntentId());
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
