package com.functions.wrapped.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;

import org.junit.Test;

import com.functions.events.models.EventData;
import com.functions.events.models.EventTicketType;
import com.functions.tickets.models.Order;
import com.functions.tickets.models.Ticket;
import com.functions.wrapped.models.SportshubWrappedData.DateRange;
import com.functions.wrapped.models.SportshubWrappedData.SportBreakdown;
import com.google.cloud.Timestamp;

public class WrappedServiceTest {
    private static final ZoneId SYDNEY = ZoneId.of("Australia/Sydney");

    private static Timestamp sydneyTimestamp(int year, int month, int day, int hour, int minute) {
        ZonedDateTime zdt = ZonedDateTime.of(year, month, day, hour, minute, 0, 0, SYDNEY);
        return Timestamp.ofTimeSecondsAndNanos(zdt.toEpochSecond(), 0);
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
}
