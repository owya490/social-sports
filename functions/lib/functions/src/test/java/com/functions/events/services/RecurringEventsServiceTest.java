package com.functions.events.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import com.functions.events.models.Attendee;
import com.functions.events.models.EventTicketType;
import com.functions.events.models.NewEventData;
import com.functions.events.models.RecurrenceData;
import com.functions.events.models.ReservedSlot;
import com.functions.events.models.requests.CreateRecurrenceSeriesRequest;
import com.functions.utils.JavaUtils;
import com.google.cloud.Timestamp;
import org.junit.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Date;

public class RecurringEventsServiceTest {
    @Test
    public void createLimitsReservationsToTheReservedSlotTicketType() {
        NewEventData event = new NewEventData();
        event.setStartDate(Timestamp.parseTimestamp("2027-02-01T07:00:00Z"));
        event.setEndDate(Timestamp.parseTimestamp("2027-02-01T09:00:00Z"));
        event.setRegistrationDeadline(Timestamp.parseTimestamp("2027-02-01T06:00:00Z"));
        EventTicketType general = new EventTicketType();
        general.setId("general");
        general.setName("General Admission");
        general.setCapacity(6);
        general.setVacancy(6);
        EventTicketType other = new EventTicketType();
        other.setId("other");
        other.setName("Other");
        other.setCapacity(4);
        other.setVacancy(4);
        event.setEventTicketTypes(Map.of("general", general, "other", other));
        Instant now = Instant.parse("2027-01-11T06:30:00Z");
        List<ReservedSlot> slots = List.of(new ReservedSlot("player@example.com", "Player", 6));
        CreateRecurrenceSeriesRequest request = new CreateRecurrenceSeriesRequest("series", Map.of(),
                List.of("2027-02-01"), "18:00", "Australia/Sydney", 2, true, slots, null);

        assertEquals(slots, RecurringEventsService.newSeriesSchedule(request, event, now).getReservedSlots());

        List<ReservedSlot> tooMany = List.of(new ReservedSlot("player@example.com", "Player", 6),
                new ReservedSlot("other@example.com", "Other", 4));
        request = new CreateRecurrenceSeriesRequest("series", Map.of(), List.of("2027-02-01"), "18:00",
                "Australia/Sydney", 2, true, tooMany, null);
        try {
            RecurringEventsService.newSeriesSchedule(request, event, now);
            fail("Accepted reservations above the reserved-slot ticket type vacancy");
        } catch (IllegalArgumentException expected) {
            assertEquals("Reserved places (10) exceed available General Admission tickets (6)", expected.getMessage());
        }
    }

    @Test
    public void testCalculateAllRecurrenceDates() {
        Timestamp startTime = Timestamp.of(Date.from(Instant.now()));
        RecurrenceData.Frequency frequency = RecurrenceData.Frequency.WEEKLY;
        int recurrenceAmount = 3;

//        System.out.println(RecurringEventsService.calculateAllRecurrenceDates(startTime, frequency, recurrenceAmount));
    }

    @Test
    public void testDeepCopy() {
        NewEventData eventData = new NewEventData();
        eventData.setLocation("owen");
        eventData.setStartDate(Timestamp.of(Date.from(Instant.now())));

        System.out.println(eventData);
        NewEventData event = JavaUtils.deepCopy(eventData, NewEventData.class);
        System.out.println(event);

        Attendee a = new Attendee();
        a.setPhone("1");
        a.setTicketCount(1);
        System.out.println(a);

        System.out.println(eventData.getStartDate());
    }

    @Test
    public void createsOneDueRecurrenceAtATime() {
        Timestamp firstRecurrence = Timestamp.of(Date.from(Instant.parse("2026-08-23T09:00:00Z")));
        Timestamp secondRecurrence = Timestamp.of(Date.from(Instant.parse("2026-08-23T10:00:00Z")));
        RecurrenceData recurrenceData = RecurrenceData.builder()
                .recurrenceEnabled(true)
                .createDaysBefore(0)
                .allRecurrences(List.of(firstRecurrence, secondRecurrence))
                .pastRecurrences(Map.of())
                .build();

        Timestamp selectedRecurrence = RecurringEventsCronService.findNextRecurrenceToCreate(
                recurrenceData, Map.of(), LocalDate.of(2026, 8, 23), false);

        org.junit.Assert.assertEquals(firstRecurrence, selectedRecurrence);
    }

    @Test
    public void usesSydneyDateWhenSelectingDueRecurrence() {
        Timestamp recurrence = Timestamp.of(Date.from(Instant.parse("2026-08-22T14:00:00Z")));
        RecurrenceData recurrenceData = RecurrenceData.builder()
                .recurrenceEnabled(true)
                .createDaysBefore(0)
                .allRecurrences(List.of(recurrence))
                .pastRecurrences(Map.of())
                .build();

        Timestamp selectedRecurrence = RecurringEventsCronService.findNextRecurrenceToCreate(
                recurrenceData, Map.of(), LocalDate.of(2026, 8, 23), false);

        org.junit.Assert.assertEquals(recurrence, selectedRecurrence);
    }

    @Test
    public void movesPastFinalRecurrenceTemplateInactiveWhenNoEventIsCreated() {
        Timestamp recurrence = Timestamp.of(Date.from(Instant.parse("2026-08-23T09:00:00Z")));
        RecurrenceData recurrenceData = RecurrenceData.builder()
                .createDaysBefore(0)
                .allRecurrences(List.of(recurrence))
                .build();

        org.junit.Assert.assertTrue(
                RecurringEventsCronService.shouldMoveTemplateToInactiveAfterNoCreation(
                        recurrenceData, LocalDate.of(2026, 8, 24), false));
    }

    @Test
    public void keepsFutureDisabledTemplateActiveDuringManualCreation() {
        Timestamp recurrence = Timestamp.of(Date.from(Instant.parse("2026-08-23T09:00:00Z")));
        RecurrenceData recurrenceData = RecurrenceData.builder()
                .recurrenceEnabled(false)
                .createDaysBefore(0)
                .allRecurrences(List.of(recurrence))
                .build();

        org.junit.Assert.assertFalse(
                RecurringEventsCronService.shouldMoveTemplateToInactiveAfterNoCreation(
                        recurrenceData, LocalDate.of(2026, 8, 22), true));
    }

}
