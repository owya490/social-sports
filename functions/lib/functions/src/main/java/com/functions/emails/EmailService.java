package com.functions.emails;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ExecutionException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;
import com.functions.firebase.services.FirebaseService;
import com.functions.firebase.services.FirebaseService.CollectionPaths;
import com.functions.utils.JavaUtils;
import com.functions.utils.TimeUtils;
import com.functions.utils.UrlUtils;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.QueryDocumentSnapshot;

/**
 * Service for sending emails related to events.
 * Handles waitlist confirmations, waitlist notifications, purchase confirmations, and event reminders.
 */
public class EmailService {
    private static final Logger logger = LoggerFactory.getLogger(EmailService.class);
    private static final int MAX_PURCHASE_EMAIL_RETRIES = 3;
    private static final long PURCHASE_EMAIL_INITIAL_RETRY_DELAY_MS = 1000;
    private static final ZoneId SYDNEY_TIMEZONE = ZoneId.of("Australia/Sydney");
    private static final DateTimeFormatter REMINDER_LOG_DATE_FORMATTER =
            DateTimeFormatter.ofPattern("dd/MM/yyyy, HH:mm:ss");
    private static final long REMINDER_RATE_LIMIT_RETRY_DELAY_MS = 1000L;
    private static final long REMINDER_PACE_DELAY_MS = 300L;

    @FunctionalInterface
    interface PurchaseEmailSender {
        boolean send(String eventId, String visibility, String customerEmail, String fullName, String orderId)
                throws Exception;
    }

    @FunctionalInterface
    private interface BookingApprovalEmailVariablesBuilder {
        Map<String, String> build(Firestore db, DocumentSnapshot event, DocumentSnapshot order, String firstName,
                String orderId);
    }
    /**
     * Sends an email confirmation to a user who has joined the waitlist for an
     * event.
     *
     * @param eventName     The name of the event
     * @param name          The name of the user who has joined the waitlist
     * @param eventLocation The location of the event
     * @param eventUrl      The URL to the event
     * @param eventId       The ID of the event
     * @param hashedEmail   The hashed email of the user who has joined the waitlist
     * @param email         The email of the user who has joined the waitlist
     * @return true if email was sent successfully, false otherwise
     */
    public static boolean sendWaitlistEmailConfirmation(String eventName, String name, String eventLocation,
            String eventUrl,
            String eventId, String hashedEmail, String email) {
        Map<String, String> variables = Map.of(
                "name", name,
                "eventName", eventName,
                "location", eventLocation,
                "eventUrl", eventUrl,
                "eventId", eventId,
                "hashedEmail", hashedEmail);

        logger.info("Sending waitlist email confirmation to {} for event {}", email, eventName);
        return EmailClient.sendEmailWithLoopsWithRetries(EmailTemplateType.WAITLIST_CONFIRMATION, email, variables);
    }

    /**
     * Sends an email notifications to everyone on the waitlist for an event.
     *
     * @param eventName      The name of the event
     * @param name           The name of the user who is on the waitlist
     * @param eventStartDate The start date of the event
     * @param eventEndDate   The end date of the event
     * @param location       The location of the event
     * @param email          The email of the user who is on the waitlist
     * @return true if email was sent successfully, false otherwise
     */
    public static boolean sendWaitlistEmailNotification(String eventName, String name, Timestamp eventStartDate,
            Timestamp eventEndDate,
            String location, String email) {
        Map<String, String> variables = Map.of(
                "name", name,
                "eventName", eventName,
                "startDate", TimeUtils.getTimestampStringFromTimezone(eventStartDate, ZoneId.of("Australia/Sydney")),
                "endDate", TimeUtils.getTimestampStringFromTimezone(eventEndDate, ZoneId.of("Australia/Sydney")),
                "location", location);
        logger.info("Sending waitlist email notification to {} for event {}", email, eventName);
        return EmailClient.sendEmailWithLoopsWithRetries(EmailTemplateType.WAITLIST_NOTIFICATION, email, variables);
    }

    /**
     * Sends a purchase confirmation email.
     *
     * @param eventId The event ID
     * @param visibility Either "Private" or "Public"
     * @param email The recipient email
     * @param firstName The purchaser's first name
     * @param orderId The order ID
     * @return true if email was sent successfully, false otherwise
     */
    public static boolean sendPurchaseEmail(String eventId, String visibility, String email, String firstName, String orderId) {
        try {
            Firestore db = FirebaseService.getFirestore();

            DocumentSnapshot eventSnapshot = fetchNestedDocument(
                    db,
                    CollectionPaths.EVENTS,
                    CollectionPaths.ACTIVE,
                    visibility,
                    eventId);
            if (!eventSnapshot.exists()) {
                logger.error("Unable to find event provided in datastore to send email. eventId={}", eventId);
                return false;
            }

            DocumentSnapshot orderSnapshot = fetchRootDocument(db, CollectionPaths.ORDERS, orderId);
            if (!orderSnapshot.exists()) {
                logger.error("Unable to find orderId provided in datastore to send email. orderId={}", orderId);
                return false;
            }

            Map<String, String> variables = buildEmailVariables(db, eventSnapshot, orderSnapshot, firstName, orderId);

            boolean attendeeEmailSent = EmailClient.sendEmailWithLoopsWithRetries(
                    EmailTemplateType.PURCHASE,
                    email,
                    variables);
            if (!attendeeEmailSent) {
                logger.warn("Failed to send purchase email for order {} to {}", orderId, email);
                return false;
            }

            String organiserId = eventSnapshot.getString("organiserId");
            if (organiserId != null) {
                Optional<String> organiserEmail = getOrganiserEmailForTicketEmail(db, organiserId);
                if (!sendPurchaseEmailCopyToOrganiser(
                        organiserEmail,
                        organiserId,
                        variables)) {
                    logger.warn("Purchase email was sent to attendee {}, but organiser copy failed for orderId={}",
                            email, orderId);
                }
            } else {
                logger.warn("Purchase email was sent to attendee {}, but event {} has no organiserId", email, eventId);
            }

            logger.info("Successfully sent purchase email for order {} to {}", orderId, email);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.warn("Purchase email send interrupted for order {} to {}", orderId, email, e);
            return false;
        } catch (Exception e) {
            logger.error("Failed to send purchase email for order {} to {}: {}",
                    orderId, email, e.getMessage(), e);
            return false;
        }
    }

    public static boolean sendPurchaseEmailWithRetries(
            String eventId,
            String visibility,
            String customerEmail,
            String fullName,
            String orderId) {

        return sendPurchaseEmailWithRetries(
                eventId,
                visibility,
                customerEmail,
                fullName,
                orderId,
                MAX_PURCHASE_EMAIL_RETRIES,
                PURCHASE_EMAIL_INITIAL_RETRY_DELAY_MS,
                EmailService::sendPurchaseEmail);
    }

    static boolean sendPurchaseEmailWithRetries(
            String eventId,
            String visibility,
            String customerEmail,
            String fullName,
            String orderId,
            int maxRetries,
            long initialRetryDelayMs,
            PurchaseEmailSender purchaseEmailSender) {

        return retryBooleanOperation(
                "send purchase email",
                maxRetries,
                initialRetryDelayMs,
                true,
                () -> purchaseEmailSender.send(eventId, visibility, customerEmail, fullName, orderId));
    }

    public static boolean retryBooleanOperation(
            String operationName,
            int maxRetries,
            long initialDelayMs,
            boolean exponentialBackoff,
            RetryableBooleanOperation operation) {

        for (int attempt = 0; attempt < maxRetries; attempt++) {
            try {
                if (operation.run()) {
                    return true;
                }

                logger.warn("{} returned unsuccessful on attempt {}/{}",
                        operationName, attempt + 1, maxRetries);
            } catch (InterruptedException interruptedException) {
                Thread.currentThread().interrupt();
                logger.warn("{} interrupted on attempt {}/{}",
                        operationName, attempt + 1, maxRetries);
                return false;
            } catch (Exception e) {
                logger.warn("{} failed on attempt {}/{}: {}",
                        operationName, attempt + 1, maxRetries, e.getMessage(), e);
            }

            if (attempt < maxRetries - 1) {
                long delayMs = exponentialBackoff
                        ? initialDelayMs * (1L << attempt)
                        : initialDelayMs;
                logger.info("Retrying {} in {}ms", operationName, delayMs);
                if (!sleepBeforeRetry(delayMs, operationName)) {
                    return false;
                }
            }
        }

        return false;
    }

    private static boolean sleepBeforeRetry(long delayMs, String operationName) {
        try {
            Thread.sleep(delayMs);
            return true;
        } catch (InterruptedException interruptedException) {
            Thread.currentThread().interrupt();
            logger.warn("Interrupted while retrying {}", operationName);
            return false;
        }
    }

    @FunctionalInterface
    public interface RetryableBooleanOperation {
        boolean run() throws Exception;
    }

    private static DocumentSnapshot fetchRootDocument(Firestore db, String collectionPath, String documentId)
            throws ExecutionException, InterruptedException {
        return db.collection(collectionPath).document(documentId).get().get();
    }

    private static DocumentSnapshot fetchNestedDocument(
            Firestore db,
            String parentCollectionPath,
            String parentDocumentId,
            String childCollectionPath,
            String childDocumentId) throws ExecutionException, InterruptedException {
        return db.collection(parentCollectionPath)
                .document(parentDocumentId)
                .collection(childCollectionPath)
                .document(childDocumentId)
                .get()
                .get();
    }

    private static Map<String, String> buildEmailVariables(Firestore db, DocumentSnapshot event, DocumentSnapshot order,
            String firstName, String orderId) {
        Timestamp startTimestamp = getTimestampField(event, "startDate");
        Timestamp endTimestamp = getTimestampField(event, "endDate");
        Timestamp purchasedTimestamp = getTimestampField(order, "datePurchased");

        String eventTicketTypeId = resolveEventTicketTypeIdFromOrder(db, order);
        double priceInCents = extractPriceByTicketTypeId(event, eventTicketTypeId);

        List<?> tickets = (List<?>) order.get("tickets");
        String quantity = tickets != null ? String.valueOf(tickets.size()) : "0";

        return buildPurchaseEmailVariables(
                firstName,
                event.getString("name"),
                orderId,
                quantity,
                priceInCents,
                TimeUtils.formatTimestampForEmail(purchasedTimestamp),
                TimeUtils.formatTimestampForEmail(startTimestamp),
                TimeUtils.formatTimestampForEmail(endTimestamp),
                event.getString("location"));
    }

    /**
     * Variables for {@link EmailTemplateType#BOOKING_PENDING} (and organiser copy).
     * Must match the Loops template: name, eventName, organiserId, orderId, datePurchased,
     * quantity, price, startDate, endDate, location.
     */
    private static Map<String, String> buildBookingPendingEmailVariables(
            Firestore db, DocumentSnapshot event, DocumentSnapshot order, String firstName, String orderId) {
        Timestamp startTimestamp = getTimestampField(event, "startDate");
        Timestamp endTimestamp = getTimestampField(event, "endDate");
        Timestamp purchasedTimestamp = getTimestampField(order, "datePurchased");

        String eventTicketTypeId = resolveEventTicketTypeIdFromOrder(db, order);
        double priceInCents = extractPriceByTicketTypeId(event, eventTicketTypeId);

        List<?> tickets = (List<?>) order.get("tickets");
        String quantity = tickets != null ? String.valueOf(tickets.size()) : "0";

        return Map.of(
                "name", defaultString(firstName),
                "eventName", defaultString(event.getString("name")),
                "organiserId", defaultString(event.getString("organiserId")),
                "orderId", defaultString(orderId),
                "datePurchased", TimeUtils.formatTimestampForEmail(purchasedTimestamp),
                "quantity", quantity,
                "price", centsToPurchaseEmailPrice(priceInCents),
                "startDate", TimeUtils.formatTimestampForEmail(startTimestamp),
                "endDate", TimeUtils.formatTimestampForEmail(endTimestamp),
                "location", defaultString(event.getString("location")));
    }

    /**
     * Variables for {@link EmailTemplateType#BOOKING_APPROVED}.
     * Must match the Loops template: name, eventName, orderId, ticketCount.
     */
    private static Map<String, String> buildBookingApprovedEmailVariables(
            Firestore db, DocumentSnapshot event, DocumentSnapshot order, String firstName, String orderId) {
        List<?> tickets = (List<?>) order.get("tickets");
        String ticketCount = tickets != null ? String.valueOf(tickets.size()) : "0";

        return Map.of(
                "name", defaultString(firstName),
                "eventName", defaultString(event.getString("name")),
                "orderId", defaultString(orderId),
                "ticketCount", ticketCount);
    }

    private static Timestamp getTimestampField(DocumentSnapshot snapshot, String fieldName) {
        Object value = snapshot.get(fieldName);
        if (value == null) {
            logger.error("Missing required timestamp field '{}'", fieldName);
            throw new IllegalStateException("Missing required timestamp field: " + fieldName);
        }

        if (value instanceof Timestamp timestamp) {
            return timestamp;
        }

        logger.error("Unexpected timestamp type '{}' for field '{}'",
                value.getClass().getName(), fieldName);
        throw new IllegalStateException(
                "Unexpected timestamp type for field " + fieldName + ": " + value.getClass().getName());
    }

    /**
     * Extracts price in cents from {@code eventTicketTypes} by ticket type ID.
     */
    private static double extractPriceByTicketTypeId(DocumentSnapshot event, String eventTicketTypeId) {
        Object ticketTypesObj = event.get("eventTicketTypes");
        if (!(ticketTypesObj instanceof Map<?, ?> ticketTypes) || ticketTypes.isEmpty()) {
            throw new IllegalStateException("Event " + event.getId() + " has no eventTicketTypes");
        }

        Map<?, ?> ticketType = findTicketTypeMap(ticketTypes, eventTicketTypeId);
        if (ticketType == null) {
            throw new IllegalArgumentException(
                    "Ticket type " + eventTicketTypeId + " not found for event " + event.getId());
        }

        Object priceObj = ticketType.get("price");
        if (priceObj instanceof Number numericPrice) {
            return numericPrice.doubleValue();
        }
        throw new IllegalStateException(
                "Ticket type " + eventTicketTypeId + " on event " + event.getId() + " is missing price");
    }

    private static Map<?, ?> findTicketTypeMap(Map<?, ?> ticketTypes, String eventTicketTypeId) {
        Object byKey = ticketTypes.get(eventTicketTypeId);
        if (byKey instanceof Map<?, ?> ticketTypeMap) {
            return ticketTypeMap;
        }
        for (Object value : ticketTypes.values()) {
            if (value instanceof Map<?, ?> ticketTypeMap) {
                Object id = ticketTypeMap.get("id");
                if (eventTicketTypeId.equals(id)) {
                    return ticketTypeMap;
                }
            }
        }
        return null;
    }

    private static String resolveEventTicketTypeIdFromOrder(Firestore db, DocumentSnapshot order) {
        List<?> ticketIds = (List<?>) order.get("tickets");
        if (ticketIds == null || ticketIds.isEmpty()) {
            throw new IllegalStateException("Order " + order.getId() + " has no tickets");
        }
        Object firstTicketId = ticketIds.get(0);
        if (firstTicketId == null) {
            throw new IllegalStateException("Order " + order.getId() + " has null first ticket id");
        }
        try {
            DocumentSnapshot ticketSnapshot = fetchRootDocument(db, CollectionPaths.TICKETS,
                    firstTicketId.toString());
            if (!ticketSnapshot.exists()) {
                throw new IllegalStateException(
                        "Ticket " + firstTicketId + " not found for order " + order.getId());
            }
            String eventTicketTypeId = ticketSnapshot.getString("eventTicketTypeId");
            if (eventTicketTypeId == null || eventTicketTypeId.isBlank()) {
                throw new IllegalStateException("Ticket " + firstTicketId + " is missing eventTicketTypeId");
            }
            return eventTicketTypeId;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while loading ticket for order " + order.getId(), e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Failed to load ticket for order " + order.getId(), e);
        }
    }

    private static Map<String, String> buildPurchaseEmailVariables(
            String firstName,
            String eventName,
            String orderId,
            String quantity,
            Double priceInCents,
            String datePurchased,
            String startDate,
            String endDate,
            String location) {
        String resolvedFirstName = defaultString(firstName);
        String resolvedEventName = defaultString(eventName);
        String resolvedOrderId = defaultString(orderId);
        String resolvedDatePurchased = defaultString(datePurchased);
        String resolvedQuantity = quantity != null ? quantity : "0";
        String resolvedStartDate = defaultString(startDate);
        String resolvedEndDate = defaultString(endDate);
        String resolvedLocation = defaultString(location);
        return Map.of(
                "name", resolvedFirstName,
                "eventName", resolvedEventName,
                "orderId", resolvedOrderId,
                "orderLink", buildOrderLink(resolvedOrderId),
                "datePurchased", resolvedDatePurchased,
                "quantity", resolvedQuantity,
                "price", centsToPurchaseEmailPrice(priceInCents),
                "startDate", resolvedStartDate,
                "endDate", resolvedEndDate,
                "location", resolvedLocation);
    }

    private static String buildOrderLink(String orderId) {
        String resolvedOrderId = Optional.ofNullable(orderId).orElse("");
        return UrlUtils.getUrlWithCurrentEnvironment("/order/" + resolvedOrderId)
                .orElse(UrlUtils.SPORTSHUB_URL + "/order/" + resolvedOrderId);
    }

    private static String defaultString(String value) {
        return value != null ? value : "";
    }

    private static String centsToPurchaseEmailPrice(Double priceInCents) {
        if (priceInCents == null) {
            return "0.0";
        }
        BigDecimal dollars = BigDecimal.valueOf(priceInCents)
                .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP)
                .stripTrailingZeros();
        String formatted = dollars.toPlainString();
        return formatted.contains(".") ? formatted : formatted + ".0";
    }

    static Optional<String> getOrganiserEmailForTicketEmail(Firestore db, String organiserId) throws ExecutionException, InterruptedException {
        DocumentSnapshot organiserSnapshot = fetchNestedDocument(
                db,
                CollectionPaths.USERS,
                CollectionPaths.ACTIVE,
                CollectionPaths.PRIVATE,
                organiserId);

        if (!organiserSnapshot.exists()) {
            logger.error("Organiser does not exist: organiserId={}", organiserId);
            return Optional.empty();
        }

        if (Boolean.TRUE.equals(organiserSnapshot.getBoolean("sendOrganiserTicketEmails"))) {
            Object contactInfo = organiserSnapshot.get("contactInformation");
            if (contactInfo instanceof Map<?, ?> contactInfoMap) {
                @SuppressWarnings("unchecked")
                Map<String, Object> typedContactInfo = (Map<String, Object>) contactInfoMap;
                return extractContactEmail(typedContactInfo);
            }

            logger.warn("Organiser contact information is missing or malformed. organiserId={}", organiserId);
        }

        return Optional.empty();
    }

    private static Optional<String> extractContactEmail(Map<String, Object> contactInfo) {
        if (contactInfo == null) {
            return Optional.empty();
        }

        Object email = contactInfo.get("email");
        if (email instanceof String emailString && !emailString.isBlank()) {
            return Optional.of(emailString);
        }

        return Optional.empty();
    }

    private static boolean sendPurchaseEmailCopyToOrganiser(
            Optional<String> organiserEmail,
            String organiserId,
            Map<String, String> variables) {
        if (organiserEmail.isEmpty()) {
            return true;
        }

        boolean organiserEmailSent;
        try {
            organiserEmailSent = EmailClient.sendEmailWithLoopsWithRetries(
                    EmailTemplateType.PURCHASE, organiserEmail.get(), variables);
        } catch (Exception e) {
            logger.warn("Failed to send copy of purchase email to organiser {} at {}",
                    organiserId, organiserEmail.get(), e);
            return false;
        }
        if (!organiserEmailSent) {
            logger.warn("Failed to send copy of purchase email to organiser {} at {}",
                    organiserId, organiserEmail.get());
            return false;
        }

        return true;
    }

    /**
     * Sends the pending-booking email to the buyer after checkout when organiser approval is required.
     * Triggered on {@code checkout.session.completed} when the Stripe capture method is manual.
     *
     * @param eventId    The event ID
     * @param visibility Either "Private" or "Public"
     * @param email      The buyer's email address
     * @param firstName  The buyer's first name
     * @param orderId    The order ID
     * @return true if the email was sent successfully, false otherwise
     */
    public static boolean sendBookingPendingEmail(String eventId, String visibility,
            String email, String firstName, String orderId) {
        return sendBookingApprovalEmailWithTemplate(
                EmailTemplateType.BOOKING_PENDING.templateId,
                eventId,
                visibility,
                email,
                firstName,
                orderId,
                EmailService::buildBookingPendingEmailVariables);
    }

    /**
     * Sends the booking-approved email to the buyer after an organiser approves
     * a pending booking ({@link EmailTemplateType#BOOKING_APPROVED}).
     *
     * @param eventId    The event ID
     * @param visibility Either "Private" or "Public"
     * @param email      The buyer's email address
     * @param firstName  The buyer's first name
     * @param orderId    The order ID
     * @return true if the email was sent successfully, false otherwise
     */
    public static boolean sendBookingApprovedEmail(String eventId, String visibility,
            String email, String firstName, String orderId) {
        return sendBookingApprovalEmailWithTemplate(
                EmailTemplateType.BOOKING_APPROVED.templateId,
                eventId,
                visibility,
                email,
                firstName,
                orderId,
                EmailService::buildBookingApprovedEmailVariables);
    }

    /**
     * Shared implementation for booking-approval flow emails.
     * Fetches event and order data from Firestore, builds variables via {@code variablesBuilder}, and sends via Loops.
     */
    private static boolean sendBookingApprovalEmailWithTemplate(
            String templateId,
            String eventId,
            String visibility,
            String email,
            String firstName,
            String orderId,
            BookingApprovalEmailVariablesBuilder variablesBuilder) {
        try {
            Firestore db = FirebaseService.getFirestore();

            DocumentSnapshot eventSnapshot = fetchNestedDocument(
                    db, CollectionPaths.EVENTS, CollectionPaths.ACTIVE, visibility, eventId);
            if (!eventSnapshot.exists()) {
                logger.error("Unable to find event in datastore to send booking approval email. eventId={}", eventId);
                return false;
            }

            DocumentSnapshot orderSnapshot = fetchRootDocument(db, CollectionPaths.ORDERS, orderId);
            if (!orderSnapshot.exists()) {
                logger.error("Unable to find order in datastore to send booking approval email. orderId={}", orderId);
                return false;
            }

            Map<String, String> variables = variablesBuilder.build(
                    db, eventSnapshot, orderSnapshot, firstName, orderId);
            boolean sent = EmailClient.sendEmailWithLoopsWithRetries(templateId, email, variables);
            if (!sent) {
                logger.warn("Failed to send booking approval email (template={}) for order {} to {}",
                        templateId, orderId, email);
            }
            return sent;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.warn("Booking approval email send interrupted for order {} to {}", orderId, email, e);
            return false;
        } catch (Exception e) {
            logger.error("Failed to send booking approval email (template={}) for order {} to {}: {}",
                    templateId, orderId, email, e.getMessage(), e);
            return false;
        }
    }

    /**
     * Notifies the organiser of a new pending booking using the same Loops template and
     * variables as the buyer pending email ({@link EmailTemplateType#BOOKING_PENDING}).
     *
     * <p>If the organiser has not opted in to ticket-related emails
     * ({@code sendOrganiserTicketEmails == false}) the email is silently skipped (not an error).
     *
     * @param eventId      The event ID
     * @param visibility   Either "Private" or "Public"
     * @param attendeeName The buyer's name (used as {@code name} in the template, matching legacy Python)
     * @param orderId      The order ID
     * @return true unless an unexpected error occurred
     */
    public static boolean sendOrganiserPendingBookingEmail(String eventId, String visibility,
            String attendeeName, String orderId) {
        try {
            Firestore db = FirebaseService.getFirestore();

            DocumentSnapshot eventSnapshot = fetchNestedDocument(
                    db, CollectionPaths.EVENTS, CollectionPaths.ACTIVE, visibility, eventId);
            if (!eventSnapshot.exists()) {
                logger.error("Unable to find event for organiser pending booking email. eventId={}", eventId);
                return false;
            }

            String organiserId = eventSnapshot.getString("organiserId");
            if (organiserId == null || organiserId.isBlank()) {
                logger.warn("Event {} has no organiserId. Skipping organiser notification. orderId={}", eventId, orderId);
                return true;
            }

            Optional<String> organiserEmail = getOrganiserEmailForTicketEmail(db, organiserId);
            if (organiserEmail.isEmpty()) {
                logger.info("No organiser notification email configured. organiserId={}, orderId={}",
                        organiserId, orderId);
                return true;
            }

            return sendBookingApprovalEmailWithTemplate(
                    EmailTemplateType.BOOKING_PENDING.templateId,
                    eventId,
                    visibility,
                    organiserEmail.get(),
                    attendeeName,
                    orderId,
                    EmailService::buildBookingPendingEmailVariables);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.warn("Organiser pending booking email send interrupted. orderId={}", orderId, e);
            return false;
        } catch (Exception e) {
            logger.error("Failed to send organiser pending booking email. orderId={}: {}",
                    orderId, e.getMessage(), e);
            return false;
        }
    }

    /**
     * Sends a reject-booking email after tickets/order are marked as REJECTED.
     *
     * @param email recipient email
     * @param fullName purchaser full name
     * @param eventName event name
     * @param organiserId organiser ID
     * @param orderId order ID
     * @param ticketCount number of rejected tickets
     * @param startDate formatted event start date
     * @param endDate formatted event end date
     * @param location event location
     * @return true if email was sent successfully, false otherwise
     */
    public static boolean sendRejectBookingEmail(String email, String fullName, String eventName,
                                                 String organiserId, String orderId, int ticketCount,
                                                 String startDate, String endDate, String location) {
        Map<String, String> variables = Map.of(
                "name", Optional.ofNullable(fullName).orElse(""),
                "eventName", Optional.ofNullable(eventName).orElse("Event"),
                "organiserId", Optional.ofNullable(organiserId).orElse(""),
                "orderId", Optional.ofNullable(orderId).orElse(""),
                "ticketCount", String.valueOf(ticketCount),
                "startDate", Optional.ofNullable(startDate).orElse(""),
                "endDate", Optional.ofNullable(endDate).orElse(""),
                "location", Optional.ofNullable(location).orElse("")
        );

        boolean sent;
        try {
            sent = EmailClient.sendEmailWithLoopsWithRetries(
                    EmailTemplateType.BOOKING_REJECTED, email, variables);
        } catch (Exception e) {
            logger.warn("Failed to send reject booking email for order {} to {}", orderId, email, e);
            return false;
        }

        if (sent) {
            logger.info("Successfully sent reject booking email for order {} to {}", orderId, email);
        } else {
            logger.warn("Failed to send reject booking email for order {} to {}", orderId, email);
            }
        return sent;
    }

    @FunctionalInterface
    interface LoopsEmailSender {
        HttpResponseResult send(String transactionalId, String email, Map<String, String> variables) throws IOException;
    }

    @FunctionalInterface
    interface SleepFn {
        void sleep(long millis) throws InterruptedException;
    }

    record ReminderPurchaser(List<String> names, String email) {
    }

    record EventReminderVariables(
            String eventId,
            String eventName,
            String startDate,
            String endDate,
            String location,
            List<ReminderPurchaser> purchasers) {
    }

    public static void sendUpcomingEventReminders() throws Exception {
        LocalDate tomorrow = ZonedDateTime.now(SYDNEY_TIMEZONE).plusDays(1).toLocalDate();
        sendUpcomingEventReminders(
                FirebaseService.getFirestore(),
                tomorrow,
                EmailClient::sendEmailWithLoops,
                Thread::sleep);
    }

    static void sendUpcomingEventReminders(
            Firestore db,
            LocalDate tomorrow,
            LoopsEmailSender emailSender,
            SleepFn sleeper) throws Exception {
        String runId = UUID.randomUUID().toString();
        logger.info("Sending reminder emails for events for date {} uuid={}",
                tomorrow.atStartOfDay().format(REMINDER_LOG_DATE_FORMATTER), runId);

        List<EventReminderVariables> allEventsStartingTomorrow = new ArrayList<>();
        allEventsStartingTomorrow.addAll(getActiveEventsStartingTomorrow(db, tomorrow, CollectionPaths.PUBLIC));
        allEventsStartingTomorrow.addAll(getActiveEventsStartingTomorrow(db, tomorrow, CollectionPaths.PRIVATE));

        List<String> eventIds = allEventsStartingTomorrow.stream()
                .map(EventReminderVariables::eventId)
                .toList();
        logger.info("Events starting tomorrow: {} uuid={}", eventIds, runId);

        for (EventReminderVariables event : allEventsStartingTomorrow) {
            for (ReminderPurchaser purchaser : event.purchasers()) {
                String combinedName = String.join(" and ", purchaser.names());
                sendEventReminderEmail(
                        purchaser.email(),
                        combinedName,
                        event.eventName(),
                        event.eventId(),
                        event.startDate(),
                        event.endDate(),
                        event.location(),
                        emailSender,
                        sleeper);
            }
        }
    }

    static List<EventReminderVariables> getActiveEventsStartingTomorrow(
            Firestore db,
            LocalDate tomorrow,
            String visibility) throws ExecutionException, InterruptedException {
        List<EventReminderVariables> eventsStartingTomorrow = new ArrayList<>();
        List<QueryDocumentSnapshot> events = db.collection(CollectionPaths.EVENTS)
                .document(CollectionPaths.ACTIVE)
                .collection(visibility)
                .get()
                .get()
                .getDocuments();

        for (QueryDocumentSnapshot event : events) {
            String eventId = event.getId();
            Object startDateField = event.get("startDate");
            if (isMissingField(startDateField)) {
                logger.warn("Event {} is missing startDate, skipping", eventId);
                continue;
            }
            if (!(startDateField instanceof Timestamp startTimestamp)) {
                logger.error("Failed to get timestamp for event {}: unexpected type {}",
                        eventId, startDateField.getClass().getName());
                continue;
            }

            LocalDate eventStartDate = Instant.ofEpochSecond(startTimestamp.getSeconds(), startTimestamp.getNanos())
                    .atZone(SYDNEY_TIMEZONE)
                    .toLocalDate();
            if (!eventStartDate.equals(tomorrow)) {
                continue;
            }

            Object endDateField = event.get("endDate");
            if (isMissingField(endDateField)) {
                logger.warn("Event {} is missing endDate, skipping", eventId);
                continue;
            }
            if (!(endDateField instanceof Timestamp endTimestamp)) {
                logger.error("Failed to format dates for event {}: unexpected type {}",
                        eventId, endDateField.getClass().getName());
                continue;
            }

            String startDateString;
            String endDateString;
            try {
                startDateString = TimeUtils.formatTimestampForEmail(startTimestamp);
                endDateString = TimeUtils.formatTimestampForEmail(endTimestamp);
            } catch (Exception e) {
                logger.error("Failed to format dates for event {}: {}", eventId, e.getMessage());
                continue;
            }

            logger.info("{} is starting tomorrow", eventId);
            eventsStartingTomorrow.add(new EventReminderVariables(
                    eventId,
                    extractStringOrEmpty(event.get("name")),
                    startDateString,
                    endDateString,
                    extractStringOrEmpty(event.get("location")),
                    getPurchasers(db, eventId)));
        }

        return eventsStartingTomorrow;
    }

    static List<ReminderPurchaser> getPurchasers(Firestore db, String eventId) {
        try {
            DocumentSnapshot eventMetadata = fetchRootDocument(db, CollectionPaths.EVENTS_METADATA, eventId);
            if (!eventMetadata.exists()) {
                logger.warn("Event metadata missing. eventId={}", eventId);
                return List.of();
            }

            // Orders and Tickets are the source of truth for attendees.
            Map<String, Set<String>> purchaserByEmail = new TreeMap<>();
            Object orderIdsObj = eventMetadata.get("orderIds");
            if (orderIdsObj instanceof List<?> orderIds) {
                for (Object orderIdObj : orderIds) {
                    if (!(orderIdObj instanceof String orderId) || orderId.isEmpty()) {
                        continue;
                    }

                    DocumentSnapshot maybeOrder = fetchRootDocument(db, CollectionPaths.ORDERS, orderId);
                    if (!maybeOrder.exists()) {
                        logger.warn("Order missing while collecting reminder attendees. eventId={} orderId={}",
                                eventId, orderId);
                        continue;
                    }

                    if (!"APPROVED".equals(maybeOrder.get("status"))) {
                        continue;
                    }

                    int approvedTicketCount = 0;
                    Object ticketIdsObj = maybeOrder.get("tickets");
                    if (ticketIdsObj instanceof List<?> ticketIds) {
                        for (Object ticketIdObj : ticketIds) {
                            if (!(ticketIdObj instanceof String ticketId) || ticketId.isEmpty()) {
                                continue;
                            }

                            DocumentSnapshot maybeTicket = fetchRootDocument(db, CollectionPaths.TICKETS, ticketId);
                            if (!maybeTicket.exists()) {
                                logger.warn("Ticket missing while collecting reminder attendees. eventId={} ticketId={}",
                                        eventId, ticketId);
                                continue;
                            }

                            if (eventId.equals(maybeTicket.get("eventId"))
                                    && "APPROVED".equals(maybeTicket.get("status"))) {
                                approvedTicketCount++;
                            }
                        }
                    }

                    if (approvedTicketCount <= 0) {
                        continue;
                    }

                    Object emailObj = maybeOrder.get("email");
                    if (!(emailObj instanceof String purchaserEmail) || purchaserEmail.isEmpty()) {
                        continue;
                    }

                    Object fullNameObj = maybeOrder.get("fullName");
                    String purchaserName = fullNameObj instanceof String fullName ? fullName.strip() : "";

                    purchaserByEmail
                            .computeIfAbsent(purchaserEmail, ignored -> new TreeSet<>())
                            .add(purchaserName.isEmpty() ? purchaserEmail : purchaserName);
                }
            }

            List<ReminderPurchaser> purchasers = new ArrayList<>(purchaserByEmail.size());
            for (Map.Entry<String, Set<String>> entry : purchaserByEmail.entrySet()) {
                purchasers.add(new ReminderPurchaser(List.copyOf(entry.getValue()), entry.getKey()));
            }
            return purchasers;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.error("Error getting event details. eventId={} error={}", eventId, e.getMessage());
            return List.of();
        } catch (Exception e) {
            logger.error("Error getting event details. eventId={} error={}", eventId, e.getMessage());
            return List.of();
        }
    }

    static void sendEventReminderEmail(
            String email,
            String name,
            String eventName,
            String eventId,
            String startDate,
            String endDate,
            String location,
            LoopsEmailSender emailSender,
            SleepFn sleeper) throws IOException, InterruptedException {
        Map<String, String> variables = Map.of(
                "name", defaultString(name),
                "eventName", defaultString(eventName),
                "eventId", defaultString(eventId),
                "startDate", defaultString(startDate),
                "endDate", defaultString(endDate),
                "location", defaultString(location));

        String templateId = EmailTemplateType.EVENT_REMINDER.templateId;
        logger.info("Sending Loops transactional email with id {} to {} for eventId {}",
                templateId, email, eventId);

        HttpResponseResult response = emailSender.send(templateId, email, variables);

        if (response.getStatusCode() == 429) {
            logger.info("We got rate limited, retrying after 1 second. eventId={}, body={}",
                    eventId, response.getBody());
            sleeper.sleep(REMINDER_RATE_LIMIT_RETRY_DELAY_MS);
            response = emailSender.send(templateId, email, variables);
        }

        if (response.getStatusCode() != 200) {
            String logMessage = String.format("Failed to send event reminder for eventId=%s, body=%s",
                    eventId, response.getBody());
            if (isInvalidEmailResponse(response.getStatusCode(), response.getBody())) {
                logger.warn(logMessage);
            } else {
                logger.error(logMessage);
            }
        } else {
            logger.info("Successfully sent event reminder for eventId={} to {}", eventId, email);
        }

        // Loops limits transactional requests to 10 per second.
        sleeper.sleep(REMINDER_PACE_DELAY_MS);
    }

    static boolean isInvalidEmailResponse(int statusCode, String responseBody) {
        if (statusCode != 400 || responseBody == null || responseBody.isBlank()) {
            return false;
        }
        try {
            JsonNode root = JavaUtils.objectMapper.readTree(responseBody);
            if (root == null || !root.isObject()) {
                return false;
            }
            JsonNode errorNode = root.get("error");
            if (errorNode == null || !errorNode.isObject()) {
                return false;
            }
            JsonNode pathNode = errorNode.get("path");
            return pathNode != null && pathNode.isTextual() && "email".equals(pathNode.asText());
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isMissingField(Object value) {
        return value == null || (value instanceof String str && str.isEmpty());
    }

    private static String extractStringOrEmpty(Object value) {
        if (value == null) {
            return "";
        }
        return value instanceof String str ? str : value.toString();
    }
}
