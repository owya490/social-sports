package com.functions.emails;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.functions.firebase.services.FirebaseService;
import com.functions.firebase.services.FirebaseService.CollectionPaths;
import com.functions.utils.JavaUtils;
import com.functions.utils.TimeUtils;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.QueryDocumentSnapshot;

/**
 * Sends a reminder email to the purchasers of every active event that starts tomorrow in Sydney.
 */
public class EmailReminderService {
    private static final Logger logger = LoggerFactory.getLogger(EmailReminderService.class);
    private static final ZoneId SYDNEY_TIMEZONE = ZoneId.of("Australia/Sydney");
    private static final String ACTIVE_PUBLIC = "Events/Active/Public";
    private static final String ACTIVE_PRIVATE = "Events/Active/Private";
    private static final String APPROVED = "APPROVED";

    private record Purchaser(List<String> names, String email) {
    }

    // Event values stay untyped so that missing and null fields reach Loops as "" and null respectively.
    private record EventReminder(String eventId, Object eventName, String startDate, String endDate, Object location,
            List<Purchaser> purchasers) {
    }

    public static void sendEmailReminders() throws Exception {
        sendEmailReminders(getTomorrow(Instant.now()));
    }

    static LocalDate getTomorrow(Instant now) {
        return now.atZone(SYDNEY_TIMEZONE).toLocalDate().plusDays(1);
    }

    static void sendEmailReminders(LocalDate tomorrow) throws Exception {
        logger.info("Sending reminder emails for events for date {}", tomorrow);

        List<EventReminder> events = new ArrayList<>();
        events.addAll(getActiveEventsStartingTomorrow(tomorrow, ACTIVE_PUBLIC));
        events.addAll(getActiveEventsStartingTomorrow(tomorrow, ACTIVE_PRIVATE));

        logger.info("Events starting tomorrow: {}", events.stream().map(EventReminder::eventId).toList());

        for (EventReminder event : events) {
            for (Purchaser purchaser : event.purchasers()) {
                sendReminder(event, purchaser);
            }
        }
    }

    private static List<EventReminder> getActiveEventsStartingTomorrow(LocalDate tomorrow, String collection)
            throws Exception {
        List<EventReminder> events = new ArrayList<>();

        for (QueryDocumentSnapshot event : FirebaseService.getFirestore().collection(collection).get().get()
                .getDocuments()) {
            String eventId = event.getId();
            Map<String, Object> eventData = event.getData();

            Object startDate = eventData.get("startDate");
            if (startDate == null || "".equals(startDate)) {
                logger.warn("Event {} is missing startDate, skipping", eventId);
                continue;
            }
            if (!(startDate instanceof Timestamp startTimestamp)) {
                logger.error("Failed to get timestamp for event {}: startDate is not a timestamp", eventId);
                continue;
            }
            if (!startTimestamp.toSqlTimestamp().toInstant().atZone(SYDNEY_TIMEZONE).toLocalDate().equals(tomorrow)) {
                continue;
            }

            Object endDate = eventData.get("endDate");
            if (endDate == null || "".equals(endDate)) {
                logger.warn("Event {} is missing endDate, skipping", eventId);
                continue;
            }
            if (!(endDate instanceof Timestamp endTimestamp)) {
                logger.error("Failed to format dates for event {}: endDate is not a timestamp", eventId);
                continue;
            }

            logger.info("{} is starting tomorrow", eventId);
            events.add(new EventReminder(
                    eventId,
                    eventData.getOrDefault("name", ""),
                    TimeUtils.formatTimestampForEmail(startTimestamp),
                    TimeUtils.formatTimestampForEmail(endTimestamp),
                    eventData.getOrDefault("location", ""),
                    getPurchasers(eventId)));
        }

        return events;
    }

    /**
     * Reads raw documents instead of using the order and ticket repositories. The repository models default a missing
     * status to APPROVED and hide read failures, and either would email the wrong people.
     */
    @SuppressWarnings("unchecked")
    private static List<Purchaser> getPurchasers(String eventId) {
        try {
            Firestore db = FirebaseService.getFirestore();
            DocumentSnapshot metadata = db.collection(CollectionPaths.EVENTS_METADATA).document(eventId).get().get();
            if (!metadata.exists()) {
                logger.warn("Event metadata missing. eventId={}", eventId);
                return List.of();
            }

            Map<String, TreeSet<String>> namesByEmail = new TreeMap<>();
            List<String> orderIds = (List<String>) metadata.get("orderIds");
            for (String orderId : orderIds != null ? orderIds : List.<String>of()) {
                DocumentSnapshot order = db.collection(CollectionPaths.ORDERS).document(orderId).get().get();
                if (!order.exists()) {
                    logger.warn("Order missing while collecting reminder attendees. eventId={} orderId={}",
                            eventId, orderId);
                    continue;
                }
                if (!APPROVED.equals(order.get("status"))) {
                    continue;
                }

                int approvedTicketCount = 0;
                List<String> ticketIds = (List<String>) order.get("tickets");
                for (String ticketId : ticketIds != null ? ticketIds : List.<String>of()) {
                    DocumentSnapshot ticket = db.collection(CollectionPaths.TICKETS).document(ticketId).get().get();
                    if (!ticket.exists()) {
                        logger.warn("Ticket missing while collecting reminder attendees. eventId={} ticketId={}",
                                eventId, ticketId);
                        continue;
                    }
                    if (eventId.equals(ticket.get("eventId")) && APPROVED.equals(ticket.get("status"))) {
                        approvedTicketCount++;
                    }
                }
                if (approvedTicketCount == 0) {
                    continue;
                }

                String email = order.getString("email");
                String name = stripWhitespace(order.getString("fullName"));
                if (email == null || email.isEmpty()) {
                    continue;
                }
                namesByEmail.computeIfAbsent(email, key -> new TreeSet<>()).add(name.isEmpty() ? email : name);
            }

            return namesByEmail.entrySet().stream()
                    .map(entry -> new Purchaser(List.copyOf(entry.getValue()), entry.getKey()))
                    .toList();
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            logger.error("Error getting event details. eventId={} error={}", eventId, e.getMessage(), e);
            return List.of();
        }
    }

    // String.strip() keeps non-breaking spaces, which would list the same purchaser under two names.
    private static String stripWhitespace(String value) {
        return value == null ? "" : value.replaceAll("(?U)^[\\s\\x1c-\\x1f]+|[\\s\\x1c-\\x1f]+\\z", "");
    }

    private static void sendReminder(EventReminder event, Purchaser purchaser) throws Exception {
        Map<String, Object> dataVariables = new TreeMap<>();
        dataVariables.put("name", String.join(" and ", purchaser.names()));
        dataVariables.put("eventName", event.eventName());
        dataVariables.put("eventId", event.eventId());
        dataVariables.put("startDate", event.startDate());
        dataVariables.put("endDate", event.endDate());
        dataVariables.put("location", event.location());
        String templateId = EmailTemplateType.EMAIL_REMINDER.templateId;
        String jsonBody = JavaUtils.objectMapper.writeValueAsString(Map.of(
                "transactionalId", templateId,
                "email", purchaser.email(),
                "dataVariables", dataVariables));

        logger.info("Sending Loops transactional email with id {} to {} for eventId {}",
                templateId, purchaser.email(), event.eventId());

        HttpResponseResult response = EmailClient.sendLoopsRequestOnce(jsonBody);

        if (response.getStatusCode() == 429) {
            logger.info("We got rate limited, retrying after 1 second. eventId={}, body={}",
                    event.eventId(), response.getMessage());
            sleep(1000);
            response = EmailClient.sendLoopsRequestOnce(jsonBody);
        }

        // The weekly operations report counts reminders by these two log messages.
        if (response.getStatusCode() == 200) {
            logger.info("Successfully sent event reminder for eventId={} to {}", event.eventId(), purchaser.email());
        } else if (response.getStatusCode() == 400 && isEmailError(response.getMessage())) {
            logger.warn("Failed to send event reminder for eventId={}, body={}",
                    event.eventId(), response.getMessage());
        } else {
            logger.error("Failed to send event reminder for eventId={}, body={}",
                    event.eventId(), response.getMessage());
        }

        // Loops allows 10 emails a second: https://loops.so/docs/api-reference/intro#rate-limiting
        sleep(300);
    }

    private static boolean isEmailError(String responseBody) throws IOException {
        try {
            JsonNode response = JavaUtils.objectMapper.readTree(responseBody);
            return "email".equals(response.path("error").path("path").textValue());
        } catch (JsonProcessingException e) {
            return false;
        }
    }

    static void sleep(long millis) throws InterruptedException {
        Thread.sleep(millis);
    }
}
