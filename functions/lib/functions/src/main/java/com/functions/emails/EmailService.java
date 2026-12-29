package com.functions.emails;

import static com.functions.events.models.responses.DeleteRecurrenceSessionResponse.DELETED;
import static com.functions.events.models.responses.DeleteRecurrenceSessionResponse.EMAIL_INCOMPLETE;
import static com.functions.events.models.responses.DeleteRecurrenceSessionResponse.EMAIL_REVIEW_REQUIRED;

import com.functions.events.models.responses.DeleteRecurrenceSessionResponse;
import com.functions.wallet.WalletLinks;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;

import org.apache.http.impl.client.CloseableHttpClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.functions.firebase.services.FirebaseService;
import com.functions.firebase.services.FirebaseService.CollectionPaths;
import com.functions.utils.TimeUtils;
import com.functions.utils.UrlUtils;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.FieldValue;
import com.google.cloud.firestore.Firestore;

/**
 * Service for sending emails related to events.
 * Handles waitlist confirmations, waitlist notifications, and purchase confirmations.
 */
public class EmailService {
    private static final Logger logger = LoggerFactory.getLogger(EmailService.class);
    private static final int MAX_PURCHASE_EMAIL_RETRIES = 3;
    private static final long PURCHASE_EMAIL_INITIAL_RETRY_DELAY_MS = 1000;
    private static final long DELETE_EMAIL_RETRY_MS = 500;
    // Leave time for the deletion transaction and the final progress update within the 300 s request.
    static final long DELETE_EMAIL_BUDGET_NANOS = TimeUnit.SECONDS.toNanos(240);
    private static final DateTimeFormatter deletedEventDateFormat =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter attendeeListDateFormat =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC);

    public static DeleteRecurrenceSessionResponse sendRecurrenceSessionDeleteEmails(String eventId, String uid,
            DocumentReference pending) {
        return sendRecurrenceSessionDeleteEmails(eventId, uid, pending, System::nanoTime);
    }

    static DeleteRecurrenceSessionResponse sendRecurrenceSessionDeleteEmails(String eventId, String uid,
            DocumentReference pending, LongSupplier nanoTime) {
        long deadlineNanos = nanoTime.getAsLong() + DELETE_EMAIL_BUDGET_NANOS;
        LongSupplier remainingNanos = () -> deadlineNanos - nanoTime.getAsLong();
        try {
            var result = sendPendingDeleteEmails(eventId, uid, pending, remainingNanos);
            if (result == DELETED) {
                pending.delete().get(5, TimeUnit.SECONDS);
            } else if (result == EMAIL_REVIEW_REQUIRED) {
                pending.update("reviewRequired", true).get(5, TimeUnit.SECONDS);
            } else {
                pending.update("retryAt", FieldValue.delete()).get(5, TimeUnit.SECONDS);
            }
            return result;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return EMAIL_INCOMPLETE;
        } catch (Exception e) {
            logger.error("Failed to update deletion email progress. eventId={}", eventId, e);
            return EMAIL_INCOMPLETE;
        }
    }

    private static DeleteRecurrenceSessionResponse sendPendingDeleteEmails(String eventId, String uid,
            DocumentReference pending, LongSupplier remainingNanos) throws InterruptedException {
        try {
            Firestore db = FirebaseService.getFirestore();
            DocumentSnapshot event = db.collection(CollectionPaths.DELETED_EVENTS).document(eventId).get()
                    .get(remainingNanos.getAsLong(), TimeUnit.NANOSECONDS);
            if (!uid.equals(event.getString("organiserId"))) {
                logger.error("Deleted session is missing or has a different organiser. eventId={}", eventId);
                return EMAIL_INCOMPLETE;
            }
            if (Boolean.FALSE.equals(event.getBoolean("isActive"))) {
                return DELETED;
            }
            DocumentSnapshot metadata = db.collection(CollectionPaths.EVENTS_METADATA).document(eventId).get()
                    .get(remainingNanos.getAsLong(), TimeUnit.NANOSECONDS);
            if (!uid.equals(metadata.getString("organiserId"))) {
                logger.error("Deleted session metadata is missing or has a different organiser. eventId={}", eventId);
                return EMAIL_INCOMPLETE;
            }

            String name = event.getString("name");
            DocumentSnapshot progress = pending.get().get(remainingNanos.getAsLong(), TimeUnit.NANOSECONDS);
            // The organiser can edit the archive. Keep the attachment destination fixed across retries.
            String organiserEmail = progress.getString("organiserEmail");
            Timestamp start = event.getTimestamp("startDate");
            Number price = deletedEventPrice(event);
            if (!Boolean.TRUE.equals(event.getBoolean("isActive")) || name == null || organiserEmail == null
                    || organiserEmail.isBlank() || start == null || price == null) {
                logger.error("Missing email details for deleted session. eventId={}", eventId);
                return EMAIL_INCOMPLETE;
            }

            Instant now = Instant.parse(progress.getString("deletedAt"));
            List<?> sentKeys = deleteEmailIds(progress, "sent");
            List<?> reviewKeys = deleteEmailIds(progress, "review");
            Map<String, Integer> ticketCounts = new LinkedHashMap<>();
            String attendeeList = buildDeletedEventAttendeeList(db, eventId, metadata, now, ticketCounts, remainingNanos);
            String organiserName = readDeleteEmailOrganiserName(db, uid, remainingNanos);
            if (remainingNanos.getAsLong() < EmailClient.DELETE_EMAIL_REQUEST_NANOS) {
                logger.error("Delete email time budget expired before sending. eventId={}", eventId);
                return EMAIL_INCOMPLETE;
            }
            BigDecimal priceInDollars = new BigDecimal(price.toString()).movePointLeft(2)
                    .setScale(2, RoundingMode.HALF_EVEN);
            try (var client = EmailClient.deleteEmailClient()) {
                var batch = new DeleteEmailBatch(client, pending, sentKeys, reviewKeys, eventId, remainingNanos);
                var result = batch.send(EmailTemplateType.DELETE_EVENT_ORGANISER, organiserEmail, Map.of(
                        "organiser_name", organiserName,
                        "event_name", name,
                        "event_date", deletedEventDateFormat.format(start.toSqlTimestamp().toInstant())),
                        List.of(Map.of("filename", "attendees_list.txt", "contentType", "text/plain",
                                "data", Base64.getEncoder().encodeToString(attendeeList.getBytes(StandardCharsets.UTF_8)))));
                int remainingRecipients = ticketCounts.size();
                for (var recipient : ticketCounts.entrySet()) {
                    if (remainingNanos.getAsLong() < EmailClient.DELETE_EMAIL_REQUEST_NANOS) {
                        logger.error("Delete email time budget expired. eventId={} skippedRecipients={}",
                                eventId, remainingRecipients);
                        return EMAIL_INCOMPLETE;
                    }
                    var sent = batch.send(EmailTemplateType.DELETE_EVENT_ATTENDEE, recipient.getKey(), Map.of(
                            "event_name", name,
                            "event_price", priceInDollars,
                            "ticket_count", recipient.getValue(),
                            "organiser_email", organiserEmail), List.of());
                    if (sent != DELETED && result != EMAIL_INCOMPLETE) {
                        result = sent;
                    }
                    remainingRecipients--;
                }
                return result == DELETED && !reviewKeys.isEmpty() ? EMAIL_REVIEW_REQUIRED : result;
            }
        } catch (InterruptedException e) {
            throw e;
        } catch (Exception e) {
            logger.error("Failed to prepare deleted session emails. eventId={}", eventId, e);
            return EMAIL_INCOMPLETE;
        }
    }

    private static Number deletedEventPrice(DocumentSnapshot event) {
        if (event.get("eventTicketTypes") instanceof Map<?, ?> types && types.size() == 1
                && types.values().iterator().next() instanceof Map<?, ?> ticket
                && ticket.get("price") instanceof Number price) {
            return price;
        }
        return (Number) event.get("price");
    }

    private static String buildDeletedEventAttendeeList(Firestore db, String eventId, DocumentSnapshot metadata,
            Instant now, Map<String, Integer> ticketCounts, LongSupplier remainingNanos)
            throws ExecutionException, InterruptedException, TimeoutException {
        StringBuilder list = new StringBuilder("Event Attendees List\n").append("=".repeat(50)).append("\n\n");
        int attendeeCount = 0;
        List<?> orderIds = deleteEmailIds(metadata, "orderIds");
        Map<String, DocumentSnapshot> orders = readDeleteEmailDocuments(db, CollectionPaths.ORDERS, orderIds, remainingNanos);
        List<DocumentSnapshot> approvedOrders = new ArrayList<>();
        for (Object orderId : orderIds) {
            DocumentSnapshot order = orders.get(orderId);
            if (order == null || !order.exists()) {
                logger.warn("Missing order for deleted session. eventId={} orderId={}", eventId, orderId);
            } else if ("APPROVED".equals(order.getString("status"))) {
                approvedOrders.add(order);
            }
        }
        List<?> ticketIds = approvedOrders.stream().flatMap(order -> deleteEmailIds(order, "tickets").stream()).toList();
        Map<String, DocumentSnapshot> tickets = readDeleteEmailDocuments(db, CollectionPaths.TICKETS, ticketIds, remainingNanos);
        for (DocumentSnapshot order : approvedOrders) {
            int count = 0;
            for (Object ticketId : deleteEmailIds(order, "tickets")) {
                DocumentSnapshot ticket = tickets.get(ticketId);
                if (ticket == null || !ticket.exists()) {
                    logger.warn("Missing ticket for deleted session. eventId={} ticketId={}", eventId, ticketId);
                } else if (eventId.equals(ticket.getString("eventId")) && "APPROVED".equals(ticket.getString("status"))) {
                    count++;
                }
            }
            if (count == 0) {
                continue;
            }
            String email = order.getString("email");
            String name = order.getString("fullName");
            if (name == null || name.isEmpty()) {
                name = email == null || email.isEmpty() ? "Attendee" : email;
            }
            list.append("Attendee #").append(++attendeeCount).append("\nName: ").append(name)
                    .append("\nEmail: ").append(email == null ? "None" : email)
                    .append("\nTickets: ").append(count).append('\n').append("-".repeat(30)).append("\n\n");
            if (email != null && !email.isBlank()) {
                ticketCounts.merge(email.trim().toLowerCase(Locale.ROOT), count, Integer::sum);
            }
        }
        return list.append("Total Attendees: ").append(attendeeCount).append("\nGenerated on: ")
                .append(attendeeListDateFormat.format(now)).append('\n').toString();
    }

    private static List<?> deleteEmailIds(DocumentSnapshot document, String field) {
        List<?> ids = (List<?>) document.get(field);
        return ids == null ? List.of() : ids;
    }

    private static Map<String, DocumentSnapshot> readDeleteEmailDocuments(Firestore db, String collection,
            List<?> ids, LongSupplier remainingNanos) throws InterruptedException, ExecutionException, TimeoutException {
        if (ids.isEmpty()) {
            return Map.of();
        }
        var documents = db.collection(collection);
        DocumentReference[] refs = ids.stream().distinct().map(id -> documents.document((String) id))
                .toArray(DocumentReference[]::new);
        Map<String, DocumentSnapshot> snapshots = new HashMap<>();
        for (DocumentSnapshot snapshot : db.getAll(refs).get(remainingNanos.getAsLong(), TimeUnit.NANOSECONDS)) {
            snapshots.put(snapshot.getId(), snapshot);
        }
        return snapshots;
    }

    private static String readDeleteEmailOrganiserName(Firestore db, String uid, LongSupplier remainingNanos)
            throws InterruptedException {
        try {
            DocumentSnapshot organiser = db.collection(CollectionPaths.USERS).document(CollectionPaths.ACTIVE)
                    .collection(CollectionPaths.PUBLIC).document(uid).get()
                    .get(remainingNanos.getAsLong(), TimeUnit.NANOSECONDS);
            return Optional.ofNullable(organiser.getString("firstName")).orElse("");
        } catch (ExecutionException | TimeoutException | RuntimeException e) {
            logger.error("Failed to read organiser name for delete email. organiserId={}", uid, e);
        }
        return "";
    }

    private record DeleteEmailBatch(CloseableHttpClient client, DocumentReference pending, List<?> sentKeys,
            List<?> reviewKeys, String eventId, LongSupplier remainingNanos) {
        DeleteRecurrenceSessionResponse send(EmailTemplateType template, String email, Map<String, ?> variables,
                List<Map<String, String>> attachments) throws InterruptedException {
            try {
                String identity = eventId + "\n" + template.templateId + "\n" + email;
                String key = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                        .digest(identity.getBytes(StandardCharsets.UTF_8)));
                if (sentKeys.contains(key)) {
                    return DELETED;
                }
                if (reviewKeys.contains(key)) {
                    return EMAIL_REVIEW_REQUIRED;
                }
                int status = post(template, email, variables, attachments, key);
                if (status >= 200 && status < 300) {
                    pending.update("sent", FieldValue.arrayUnion(key)).get(remainingNanos.getAsLong(), TimeUnit.NANOSECONDS);
                    return DELETED;
                }
                // Loops can retain a key even when it did not queue the email.
                if (status == 409) {
                    logger.error("Unconfirmed {} email. eventId={}", template, eventId);
                    pending.update("review", FieldValue.arrayUnion(key)).get(remainingNanos.getAsLong(), TimeUnit.NANOSECONDS);
                    return EMAIL_REVIEW_REQUIRED;
                }
                logger.error("Failed to send {} email. eventId={}", template, eventId);
            } catch (InterruptedException e) {
                throw e;
            } catch (Exception e) {
                logger.error("Failed to send {} email. eventId={}", template, eventId, e);
            }
            return EMAIL_INCOMPLETE;
        }

        private int post(EmailTemplateType template, String email, Map<String, ?> variables,
                List<Map<String, String>> attachments, String key) throws IOException, InterruptedException, TimeoutException {
            int attempts = template == EmailTemplateType.DELETE_EVENT_ATTENDEE ? 3 : 1;
            for (int attempt = 1; attempt <= attempts; attempt++) {
                if (remainingNanos.getAsLong() < EmailClient.DELETE_EMAIL_REQUEST_NANOS) {
                    break;
                }
                try {
                    int status = EmailClient.sendDeleteEmailWithLoops(client, template.templateId, email, variables,
                            attachments, key);
                    if (attempt == attempts || (status < 500 && status != 408 && status != 429)) {
                        return status;
                    }
                } catch (IOException e) {
                    if (attempt == attempts) {
                        throw e;
                    }
                }
                if (remainingNanos.getAsLong() < EmailClient.DELETE_EMAIL_REQUEST_NANOS
                        + TimeUnit.MILLISECONDS.toNanos(DELETE_EMAIL_RETRY_MS)) {
                    break;
                }
                TimeUnit.MILLISECONDS.sleep(DELETE_EMAIL_RETRY_MS);
            }
            throw new TimeoutException("Delete email time budget expired");
        }
    }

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
     * Tells a buyer that the event was deleted before their payment finished.
     */
    public static boolean sendDeletedEventEmail(String email, DocumentSnapshot deletedEvent, long unitPriceCents,
            long ticketCount) {
        return EmailClient.sendEmailWithLoopsWithRetries(EmailTemplateType.DELETE_EVENT_ATTENDEE, email, Map.of(
                "event_name", Optional.ofNullable(deletedEvent.getString("name")).orElse("Event"),
                "event_price", BigDecimal.valueOf(unitPriceCents, 2).toPlainString(),
                "ticket_count", String.valueOf(ticketCount),
                "organiser_email", Optional.ofNullable(deletedEvent.getString("userEmail")).orElse("")));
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

            var purchaserVariables = new HashMap<>(variables);
            purchaserVariables.putAll(buildWalletVariables(orderId, variables.get("orderLink")));
            boolean attendeeEmailSent = EmailClient.sendEmailWithLoopsWithRetries(
                    EmailTemplateType.PURCHASE,
                    email,
                    purchaserVariables);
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

    static Map<String, String> buildWalletVariables(String orderId, String orderLink) {
        return WalletLinks.forOrder(orderId, orderLink)
                .map(links -> Map.of(
                        "orderLink", links.orderLink(),
                        "appleWalletLink", links.appleWalletLink(),
                        "googleWalletLink", links.googleWalletLink()))
                .orElseGet(Map::of);
    }

    private static Map<String, String> buildBookingApprovedEmailVariables(
            Firestore db, DocumentSnapshot event, DocumentSnapshot order, String firstName, String orderId) {
        List<?> tickets = (List<?>) order.get("tickets");
        String ticketCount = tickets != null ? String.valueOf(tickets.size()) : "0";

        var variables = new HashMap<>(Map.of(
                "name", defaultString(firstName),
                "eventName", defaultString(event.getString("name")),
                "orderId", defaultString(orderId),
                "ticketCount", ticketCount));
        variables.putAll(buildWalletVariables(orderId, buildOrderLink(orderId)));
        return variables;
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
}
