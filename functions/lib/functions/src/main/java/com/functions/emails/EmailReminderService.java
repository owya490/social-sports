package com.functions.emails;

import static com.functions.tickets.models.OrderAndTicketStatus.APPROVED;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ExecutionException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.functions.events.models.EventMetadata;
import com.functions.events.repositories.EventsRepository;
import com.functions.events.repositories.EventsRepository.ReminderEvent;
import com.functions.tickets.models.Order;
import com.functions.tickets.repositories.OrdersRepository;
import com.functions.tickets.repositories.TicketsRepository;
import com.functions.utils.TimeUtils;

public class EmailReminderService {
    private static final Logger logger = LoggerFactory.getLogger(EmailReminderService.class);
    private static final ZoneId SYDNEY = ZoneId.of("Australia/Sydney");
    private static final long SEND_INTERVAL_MS = 300;

    public static void sendUpcomingEventReminders() throws ExecutionException, InterruptedException {
        sendRemindersFor(LocalDate.now(SYDNEY).plusDays(1));
    }

    static void sendRemindersFor(LocalDate date) throws ExecutionException, InterruptedException {
        List<ReminderEvent> events = EventsRepository.getActiveEventsStartingOn(date, SYDNEY);
        logger.info("Sending reminders for {} events on {}", events.size(), date);

        for (ReminderEvent event : events) {
            Map<String, Set<String>> namesByEmail = getPurchasers(event.id());
            for (var purchaser : namesByEmail.entrySet()) {
                String name = String.join(" and ", purchaser.getValue());
                sendReminder(event, purchaser.getKey(), name);
                Thread.sleep(SEND_INTERVAL_MS);
            }
        }
    }

    static Map<String, Set<String>> getPurchasers(String eventId) {
        List<String> orderIds = EventsRepository.getEventMetadataById(eventId)
                .map(EventMetadata::getOrderIds)
                .orElse(List.of());

        Map<String, Set<String>> namesByEmail = new TreeMap<>();
        for (Order order : OrdersRepository.getOrdersByIds(validIds(orderIds))) {
            String email = order.getEmail();
            if (order.getStatus() != APPROVED || email == null || email.isBlank()) {
                continue;
            }
            if (!hasApprovedTicket(order, eventId)) {
                continue;
            }
            String name = order.getFullName();
            namesByEmail.computeIfAbsent(email, ignored -> new TreeSet<>())
                    .add(name == null || name.isBlank() ? email : name.strip());
        }
        return namesByEmail;
    }

    private static boolean hasApprovedTicket(Order order, String eventId) {
        return validIds(order.getTickets()).stream()
                .map(TicketsRepository::getTicketById)
                .flatMap(Optional::stream)
                .anyMatch(ticket -> ticket.getStatus() == APPROVED && eventId.equals(ticket.getEventId()));
    }

    private static List<String> validIds(List<String> ids) {
        if (ids == null) {
            return List.of();
        }
        return ids.stream().filter(id -> id != null && !id.isBlank()).distinct().toList();
    }

    private static void sendReminder(ReminderEvent event, String email, String name) {
        Map<String, String> variables = Map.of(
                "name", name,
                "eventName", event.name(),
                "eventId", event.id(),
                "startDate", TimeUtils.formatTimestampForEmail(event.start()),
                "endDate", TimeUtils.formatTimestampForEmail(event.end()),
                "location", event.location());

        boolean sent = EmailClient.sendEmailWithLoopsWithRetries(EmailTemplateType.EVENT_REMINDER, email, variables);
        if (sent) {
            logger.info("Successfully sent event reminder for eventId={}", event.id());
        } else {
            logger.error("Failed to send event reminder for eventId={}", event.id());
        }
    }
}
