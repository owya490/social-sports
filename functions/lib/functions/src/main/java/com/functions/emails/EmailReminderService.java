package com.functions.emails;

import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.functions.emails.requests.LoopsRequest;
import com.functions.events.models.EventMetadata;
import com.functions.events.repositories.EventsRepository;
import com.functions.firebase.services.FirebaseService.CollectionPaths;
import com.functions.tickets.models.Order;
import com.functions.tickets.models.OrderAndTicketStatus;
import com.functions.tickets.repositories.OrdersRepository;
import com.functions.tickets.repositories.TicketsRepository;
import com.functions.utils.JavaUtils;
import com.functions.utils.TimeUtils;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentSnapshot;

/**
 * Emails the purchasers of every active event that starts on a given Sydney date.
 */
public class EmailReminderService {
    private static final Logger logger = LoggerFactory.getLogger(EmailReminderService.class);
    private static final ZoneId SYDNEY_TIMEZONE = ZoneId.of("Australia/Sydney");

    public static void sendEmailReminders(LocalDate date) throws Exception {
        logger.info("Sending reminder emails for events for date {}", date);
        Timestamp from = TimeUtils.convertZonedDateTimeToTimestamp(date.atStartOfDay(SYDNEY_TIMEZONE));
        Timestamp until = TimeUtils.convertZonedDateTimeToTimestamp(date.plusDays(1).atStartOfDay(SYDNEY_TIMEZONE));

        // Both reads finish before the first email, so a failed read cannot leave a run half sent.
        List<DocumentSnapshot> events = new ArrayList<>();
        events.addAll(EventsRepository.getActiveEventsStartingBetween(CollectionPaths.PUBLIC, from, until));
        events.addAll(EventsRepository.getActiveEventsStartingBetween(CollectionPaths.PRIVATE, from, until));
        List<LoopsRequest> reminders = new ArrayList<>();
        for (DocumentSnapshot event : events) {
            try {
                reminders.addAll(buildReminders(event));
            } catch (RuntimeException e) {
                logger.error("Failed to build reminders for event {}", event.getId(), e);
            }
        }

        for (LoopsRequest reminder : reminders) {
            sendReminder(reminder);
        }
    }

    private static List<LoopsRequest> buildReminders(DocumentSnapshot event) {
        String startDate = TimeUtils.formatTimestampForEmail(event.getTimestamp("startDate"));
        String endDate = TimeUtils.formatTimestampForEmail(event.getTimestamp("endDate"));

        return getPurchaserNamesByEmail(event.getId()).entrySet().stream()
                .map(purchaser -> LoopsRequest.builder()
                        .transactionalId(EmailTemplateType.EMAIL_REMINDER.templateId)
                        .email(purchaser.getKey())
                        .dataVariables(Map.of(
                                "name", String.join(" and ", purchaser.getValue()),
                                "eventName", Objects.toString(event.get("name"), ""),
                                "eventId", event.getId(),
                                "startDate", startDate,
                                "endDate", endDate,
                                "location", Objects.toString(event.get("location"), "")))
                        .build())
                .toList();
    }

    private static Map<String, Set<String>> getPurchaserNamesByEmail(String eventId) {
        Map<String, Set<String>> namesByEmail = new TreeMap<>();
        List<String> orderIds = EventsRepository.getEventMetadataById(eventId)
                .map(EventMetadata::getOrderIds)
                .orElse(List.of());

        for (Order order : OrdersRepository.getOrdersByIds(orderIds)) {
            String email = Objects.toString(order.getEmail(), "");
            if (order.getStatus() != OrderAndTicketStatus.APPROVED || email.isEmpty()
                    || !hasApprovedTicket(order, eventId)) {
                continue;
            }
            String name = Objects.toString(order.getFullName(), "").strip();
            namesByEmail.computeIfAbsent(email, key -> new TreeSet<>()).add(name.isEmpty() ? email : name);
        }
        return namesByEmail;
    }

    private static boolean hasApprovedTicket(Order order, String eventId) {
        return TicketsRepository.getTicketsByIds(order.getTickets()).stream()
                .anyMatch(ticket -> eventId.equals(ticket.getEventId())
                        && ticket.getStatus() == OrderAndTicketStatus.APPROVED);
    }

    private static void sendReminder(LoopsRequest reminder) throws Exception {
        HttpResponseResult response = send(reminder);
        if (response.getStatusCode() == 429) {
            Thread.sleep(1000);
            response = send(reminder);
        }

        String eventId = reminder.getDataVariables().get("eventId");
        // The weekly operations report counts reminders by these two messages.
        if (response.getStatusCode() == 200) {
            logger.info("Successfully sent event reminder for eventId={} to {}", eventId, reminder.getEmail());
        } else if (response.getStatusCode() == 400 && isEmailError(response.getMessage())) {
            logger.warn("Failed to send event reminder for eventId={}, body={}", eventId, response.getMessage());
        } else {
            logger.error("Failed to send event reminder for eventId={}, body={}", eventId, response.getMessage());
        }

        // Loops allows 10 emails a second: https://loops.so/docs/api-reference/intro#rate-limiting
        Thread.sleep(300);
    }

    private static HttpResponseResult send(LoopsRequest reminder) throws IOException {
        return EmailClient.sendEmailWithLoops(
                reminder.getTransactionalId(), reminder.getEmail(), reminder.getDataVariables());
    }

    // A wrong address is the purchaser's mistake, so it must not raise an error alert.
    private static boolean isEmailError(String responseBody) {
        try {
            return "email".equals(JavaUtils.objectMapper.readTree(responseBody).at("/error/path").textValue());
        } catch (JsonProcessingException e) {
            return false;
        }
    }
}
