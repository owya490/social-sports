package com.functions.wrapped.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.junit.Test;

import com.functions.events.models.EventData;
import com.functions.events.models.EventTicketType;
import com.functions.tickets.models.Order;
import com.functions.tickets.models.OrderAndTicketStatus;
import com.functions.tickets.models.Ticket;
import com.functions.tickets.services.TicketsService;
import com.functions.wrapped.models.SportshubWrappedData.DateRange;
import com.functions.wrapped.models.SportshubWrappedData.MostPopularEvent;
import com.functions.wrapped.models.SportshubWrappedData.SportBreakdown;
import com.functions.wrapped.models.SportshubWrappedData.TopAttendee;
import com.google.cloud.Timestamp;

public class WrappedServiceTest {
    private static final ZoneId SYDNEY = ZoneId.of("Australia/Sydney");

    private static Timestamp sydneyTimestamp(int year, int month, int day, int hour, int minute) {
        ZonedDateTime zdt = ZonedDateTime.of(year, month, day, hour, minute, 0, 0, SYDNEY);
        return Timestamp.ofTimeSecondsAndNanos(zdt.toEpochSecond(), 0);
    }

    private static Order orderWithTickets(String orderId, String email, String fullName, int ticketCount) {
        Order order = new Order();
        order.setOrderId(orderId);
        order.setEmail(email);
        order.setFullName(fullName);
        order.setTickets(IntStream.range(0, ticketCount)
                .mapToObj(i -> orderId + "-ticket-" + i)
                .toList());
        return order;
    }

    private static EventData eventAt(
            int year,
            int month,
            int day,
            int startHour,
            int durationHours,
            String sport,
            Integer capacity,
            Integer vacancy) {
        EventData event = new EventData();
        event.setStartDate(sydneyTimestamp(year, month, day, startHour, 0));
        event.setEndDate(sydneyTimestamp(year, month, day, startHour, 0));
        if (durationHours > 0) {
            ZonedDateTime end = ZonedDateTime.of(year, month, day, startHour, 0, 0, 0, SYDNEY)
                    .plusHours(durationHours);
            event.setEndDate(Timestamp.ofTimeSecondsAndNanos(end.toEpochSecond(), 0));
        }
        event.setSport(sport);
        event.setCapacity(capacity);
        event.setVacancy(vacancy);
        return event;
    }

    @Test
    public void calculateDateRange_usesTodayDuringRequestedYear() {
        DateRange range = WrappedService.calculateDateRange(2026, LocalDate.of(2026, 12, 10));

        assertEquals("2026-01-01", range.getFrom());
        assertEquals("2026-12-10", range.getTo());
    }

    @Test
    public void calculateDateRange_capsAtYearEndForPastYears() {
        DateRange range = WrappedService.calculateDateRange(2026, LocalDate.of(2027, 1, 15));

        assertEquals("2026-01-01", range.getFrom());
        assertEquals("2026-12-31", range.getTo());
    }

    @Test
    public void isTimestampInSydneyDateRange_usesSydneyCalendarDate() {
        DateRange range2026 = new DateRange("2026-01-01", "2026-12-31");
        // 2026-01-01 09:00 AEDT is 2025-12-31 22:00 UTC.
        Timestamp jan1MorningSydney = sydneyTimestamp(2026, 1, 1, 9, 0);
        // 2027-01-01 09:00 AEDT is 2026-12-31 22:00 UTC.
        Timestamp nextYearMorningSydney = sydneyTimestamp(2027, 1, 1, 9, 0);

        assertTrue(WrappedService.isTimestampInSydneyDateRange(jan1MorningSydney, range2026));
        assertFalse(WrappedService.isTimestampInSydneyDateRange(nextYearMorningSydney, range2026));
    }

    @Test
    public void approvedBookings_countsOnlyApprovedTicketsOnApprovedOrders() {
        Order mixed = orderWithTickets("mixed", "alice@example.com", "Alice", 3);
        Order pending = orderWithTickets("pending", "bob@example.com", "Bob", 1);
        pending.setStatus(OrderAndTicketStatus.PENDING);
        Order rejected = orderWithTickets("rejected", "cara@example.com", "Cara", 1);
        rejected.setStatus(OrderAndTicketStatus.REJECTED);
        Order cancelled = orderWithTickets("cancelled", "alice@example.com", "Alice", 1);

        Ticket approved = new Ticket();
        approved.setPrice(1500);
        Ticket pendingTicket = new Ticket();
        pendingTicket.setStatus(OrderAndTicketStatus.PENDING);
        Ticket rejectedTicket = new Ticket();
        rejectedTicket.setStatus(OrderAndTicketStatus.REJECTED);

        Map<Order, List<Ticket>> first = WrappedService.approvedBookings(Map.of(
                mixed, List.of(approved, pendingTicket, rejectedTicket),
                pending, List.of(approved),
                rejected, List.of(approved)));
        Map<Order, List<Ticket>> second = WrappedService.approvedBookings(Map.of(
                cancelled, List.of(rejectedTicket)));
        var events = Map.of("first", first, "second", second);

        assertEquals(Map.of(mixed, List.of(approved)), first);
        assertTrue(second.isEmpty());
        assertEquals(1, TicketsService.calculateTotalTicketCount(first));
        assertEquals(1500L, TicketsService.calculateNetSales(first));
        assertEquals(new WrappedService.AttendeeRetention(1, 0), WrappedService.calculateAttendeeRetention(events));
        assertEquals(1, WrappedService.calculateTopRegularAttendees(events).get(0).getAttendanceCount());
    }

    @Test
    public void calculateAttendeeRetention_countsUniqueAndRepeatAttendeesAcrossEvents() {
        Order alice1 = new Order();
        alice1.setEmail("Alice@Example.com");
        Order alice2 = new Order();
        alice2.setEmail("alice@example.com");
        Order bob = new Order();
        bob.setEmail("bob@example.com");
        Order cara = new Order();
        cara.setEmail("cara@example.com");

        Map<String, Map<Order, List<Ticket>>> map = Map.of(
                "evt-1", Map.of(alice1, List.of(), bob, List.of()),
                "evt-2", Map.of(alice2, List.of(), cara, List.of()));

        WrappedService.AttendeeRetention result = WrappedService.calculateAttendeeRetention(map);

        assertEquals(3, result.uniqueAttendees());
        assertEquals(33, result.repeatAttendeeRate());
    }

    @Test
    public void calculateTopRegularAttendees_returnsTopTenSortedDescendingWhenMoreThanTenExist() {
        Map<Order, List<Ticket>> event1Orders = new HashMap<>();
        Map<Order, List<Ticket>> event2Orders = new HashMap<>();

        int[] counts = {4, 11, 2, 9, 12, 6, 1, 8, 10, 3, 7, 5};
        for (int i = 0; i < counts.length; i++) {
            int count = counts[i];
            String email = "player" + count + "@example.com";
            String name = "Player " + count;
            Order order = orderWithTickets("ord-" + i, email, name, count);
            if (i % 2 == 0) {
                event1Orders.put(order, Collections.nCopies(count, new Ticket()));
            } else {
                event2Orders.put(order, Collections.nCopies(count, new Ticket()));
            }
        }

        List<TopAttendee> topAttendees = WrappedService.calculateTopRegularAttendees(
                Map.of("evt-1", event1Orders, "evt-2", event2Orders));

        assertEquals(10, topAttendees.size());
        for (int rank = 0; rank < 10; rank++) {
            int expectedCount = 12 - rank;
            TopAttendee attendee = topAttendees.get(rank);
            assertEquals("Player " + expectedCount, attendee.getName());
            assertEquals("player" + expectedCount + "@example.com", attendee.getEmail());
            assertEquals(expectedCount, attendee.getAttendanceCount());
        }
    }

    @Test
    public void calculateTopRegularAttendees_returnsAllSortedWhenFewerThanTenExist() {
        Map<Order, List<Ticket>> event1Orders = Map.of(
                orderWithTickets("ord-1", "cara@example.com", "Cara", 2),
                Collections.nCopies(2, new Ticket()),
                orderWithTickets("ord-2", "alice@example.com", "Alice", 5),
                Collections.nCopies(5, new Ticket()));
        Map<Order, List<Ticket>> event2Orders = Map.of(
                orderWithTickets("ord-3", "bob@example.com", "Bob", 4),
                Collections.nCopies(4, new Ticket()),
                orderWithTickets("ord-4", "alice@example.com", "Alice", 3),
                Collections.nCopies(3, new Ticket()));

        List<TopAttendee> topAttendees = WrappedService.calculateTopRegularAttendees(
                Map.of("evt-1", event1Orders, "evt-2", event2Orders));

        assertEquals(3, topAttendees.size());
        assertEquals("alice@example.com", topAttendees.get(0).getEmail());
        assertEquals(8, topAttendees.get(0).getAttendanceCount());
        assertEquals("bob@example.com", topAttendees.get(1).getEmail());
        assertEquals(4, topAttendees.get(1).getAttendanceCount());
        assertEquals("cara@example.com", topAttendees.get(2).getEmail());
        assertEquals(2, topAttendees.get(2).getAttendanceCount());
        assertTrue(WrappedService.calculateTopRegularAttendees(Map.of()).isEmpty());
    }

    @Test
    public void calculateSoldOutEvents_checksLegacyAndTicketTypeCapacity() {
        EventData soldOutLegacy = eventAt(2026, 3, 5, 19, 2, "volleyball", 18, 0);
        EventData openLegacy = eventAt(2026, 3, 12, 19, 2, "volleyball", 18, 3);

        EventData soldOutTicketTypes = eventAt(2026, 3, 19, 19, 2, "badminton", 20, 5);
        EventTicketType ga = new EventTicketType();
        ga.setCapacity(12);
        ga.setVacancy(0);
        EventTicketType member = new EventTicketType();
        member.setCapacity(8);
        member.setVacancy(0);
        soldOutTicketTypes.setEventTicketTypes(Map.of("ga", ga, "member", member));

        assertEquals(2, WrappedService.calculateSoldOutEvents(
                List.of(soldOutLegacy, openLegacy, soldOutTicketTypes)));
    }

    @Test
    public void calculateClubhouseRhythmAndSportsStats() {
        // 3 consecutive Thursday evenings in October + 1 Saturday morning in November
        EventData e1 = eventAt(2026, 10, 1, 19, 2, "Volleyball", 16, 0);
        EventData e2 = eventAt(2026, 10, 8, 19, 2, "volleyball", 16, 2);
        EventData e3 = eventAt(2026, 10, 15, 18, 3, "Badminton", 12, 0);
        EventData e4 = eventAt(2026, 11, 7, 9, 2, "volleyball", 16, 4);
        // Malformed 48-hour duration should be ignored by total hours
        EventData malformedDuration = eventAt(2026, 11, 14, 10, 48, "tennis", 8, 1);

        List<EventData> events = List.of(e1, e2, e3, e4, malformedDuration);

        assertEquals(9, WrappedService.calculateTotalHoursHosted(events));
        assertEquals("October", WrappedService.calculateBusiestMonth(events).monthName());
        assertEquals(3, WrappedService.calculateBusiestMonth(events).eventCount());
        assertEquals("Thursday", WrappedService.calculateFavoriteDayOfWeek(events));
        assertEquals("Evening", WrappedService.calculateFavoriteTimeSlot(events));
        assertEquals(3, WrappedService.calculateLongestStreakWeeks(events));

        List<SportBreakdown> breakdown = WrappedService.calculateSportsBreakdown(events);
        assertEquals(3, breakdown.size());
        assertEquals("volleyball", breakdown.get(0).getSport());
        assertEquals(3, breakdown.get(0).getEventCount());
        assertEquals("badminton", breakdown.get(1).getSport());
        assertEquals(1, breakdown.get(1).getEventCount());
        assertEquals("tennis", breakdown.get(2).getSport());
        assertEquals(1, breakdown.get(2).getEventCount());
    }

    @Test
    public void calculateTopEventsByRevenue_returnsTopFiveSortedByRevenueThenViews() {
        List<EventData> events = new java.util.ArrayList<>();
        Map<String, Map<Order, List<Ticket>>> orderMap = new HashMap<>();

        long[] revenues = { 5000L, 12000L, 12000L, 8000L, 3000L, 1000L, 0L };
        int[] views = { 40, 100, 250, 80, 30, 15, 0 };

        for (int i = 0; i < revenues.length; i++) {
            EventData event = new EventData();
            String eventId = "evt-" + i;
            event.setEventId(eventId);
            event.setName("Event " + i);
            event.setAccessCount(views[i]);
            events.add(event);

            if (revenues[i] > 0) {
                Order order = new Order();
                order.setOrderId("ord-" + i);
                order.setDiscounts(0L);
                Ticket ticket = new Ticket();
                ticket.setPrice(revenues[i]);
                orderMap.put(eventId, Map.of(order, List.of(ticket)));
            }
        }

        List<MostPopularEvent> topEvents = WrappedService.calculateTopEventsByRevenue(events, orderMap);

        assertEquals(5, topEvents.size());
        // Ties on revenue ($120) break by page views descending
        assertEquals("evt-2", topEvents.get(0).getEventId());
        assertEquals(12000L, topEvents.get(0).getRevenue());
        assertEquals(250, topEvents.get(0).getAttendance());
        assertEquals("evt-1", topEvents.get(1).getEventId());
        assertEquals("evt-3", topEvents.get(2).getEventId());
        assertEquals("evt-0", topEvents.get(3).getEventId());
        assertEquals("evt-4", topEvents.get(4).getEventId());
    }

    @Test
    public void isYearGeneratable_blocks2025AndEarlierAndAllows2026() {
        assertFalse(WrappedService.isYearGeneratable(2025));
        assertFalse(WrappedService.isYearGeneratable(2024));
        assertTrue(WrappedService.isYearGeneratable(2026));
    }

    @Test(expected = IllegalStateException.class)
    public void generateWrappedData_rejectsFrozenYear2025() throws Exception {
        WrappedService.generateWrappedData("org-1", 2025);
    }
}
