package com.functions.events.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

import com.functions.events.models.EventTicketType;
import com.functions.events.models.NewEventData;
import com.functions.events.models.RecurrenceData;
import com.functions.events.models.RecurrenceDate;
import com.functions.events.models.RecurrenceDateStatus;
import com.functions.events.models.RecurrencePattern;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.ReservedSlot;
import com.functions.events.models.requests.UpdateRecurrenceSeriesRequest;
import com.functions.events.utils.RecurrenceScheduleTimes;

public class RecurrenceSeriesEditServiceTest {
    private static final Instant NOW = Instant.parse("2027-01-05T14:30:00Z");
    private static final String PAST = "2027-01-04";
    private static final String TODAY = "2027-01-05";
    private static final String FUTURE = "2027-01-06";
    private static final String NEW = "2027-01-07";
    private static final RecurrenceDate SCHEDULED = new RecurrenceDate(RecurrenceDateStatus.SCHEDULED, null);
    private static final RecurrenceDate CANCELLED = new RecurrenceDate(RecurrenceDateStatus.CANCELLED, null);
    private static final RecurrenceDate DELETED = new RecurrenceDate(RecurrenceDateStatus.CANCELLED, "deleted-event");
    private static final RecurrenceDate CREATED = new RecurrenceDate(RecurrenceDateStatus.CREATED, "live-event");

    @Test
    public void listingDatesAddsOnlyAbsentDatesAndKeepsEveryExistingStatus() {
        Map<String, RecurrenceDate> stored = Map.of(PAST, SCHEDULED, TODAY, SCHEDULED, FUTURE, CANCELLED,
                "2027-01-08", DELETED, "2027-01-09", CREATED);

        assertEquals(Map.of(PAST, SCHEDULED, TODAY, SCHEDULED, FUTURE, CANCELLED,
                "2027-01-08", DELETED, "2027-01-09", CREATED, NEW, SCHEDULED),
                merge(stored, List.of(PAST, TODAY, FUTURE, "2027-01-08", "2027-01-09", NEW), null, null));
    }

    @Test
    public void omittingDatesRemovesOnlyNonPastScheduledDates() {
        Map<String, RecurrenceDate> stored = Map.of(PAST, SCHEDULED, TODAY, SCHEDULED, FUTURE, SCHEDULED,
                "2027-01-08", CANCELLED, "2027-01-09", DELETED, "2027-01-10", CREATED);

        assertEquals(Map.of(PAST, SCHEDULED, "2027-01-08", CANCELLED, "2027-01-09", DELETED,
                "2027-01-10", CREATED), merge(stored, List.of(), null, null));
    }

    @Test
    public void cancelChangesScheduledDatesAndKeepsCancelledDatesAndDeletedEventIds() {
        Map<String, RecurrenceDate> stored = Map.of(PAST, SCHEDULED, TODAY, SCHEDULED, FUTURE, CANCELLED, NEW, DELETED);

        assertEquals(Map.of(PAST, CANCELLED, TODAY, CANCELLED, FUTURE, CANCELLED, NEW, DELETED),
                merge(stored, null, List.of(PAST, TODAY, FUTURE, NEW), null));
    }

    @Test(expected = IllegalArgumentException.class)
    public void cannotCancelACreatedDate() {
        merge(Map.of(FUTURE, CREATED), null, List.of(FUTURE), null);
    }

    @Test(expected = IllegalArgumentException.class)
    public void cannotCancelAnUnknownDateEvenWhenTheReplacementListsIt() {
        merge(Map.of(), List.of(FUTURE), List.of(FUTURE), null);
    }

    @Test
    public void restoreChangesCancelledDatesAndKeepsScheduledDatesIncludingPastDates() {
        assertEquals(Map.of(PAST, SCHEDULED, TODAY, SCHEDULED, FUTURE, SCHEDULED),
                merge(Map.of(PAST, SCHEDULED, TODAY, SCHEDULED, FUTURE, CANCELLED),
                        null, null, List.of(PAST, TODAY, FUTURE)));
    }

    @Test(expected = IllegalArgumentException.class)
    public void cannotRestoreACreatedDate() {
        merge(Map.of(FUTURE, CREATED), null, null, List.of(FUTURE));
    }

    @Test(expected = IllegalArgumentException.class)
    public void cannotRestoreADeletedSession() {
        merge(Map.of(FUTURE, DELETED), null, null, List.of(FUTURE));
    }

    @Test(expected = IllegalArgumentException.class)
    public void cannotRestoreAnUnknownDateEvenWhenTheReplacementListsIt() {
        merge(Map.of(), List.of(FUTURE), null, List.of(FUTURE));
    }

    @Test
    public void explicitCommandsWinOverTheReplacementList() {
        Map<String, RecurrenceDate> stored = Map.of(TODAY, SCHEDULED, FUTURE, SCHEDULED, NEW, CANCELLED,
                "2027-01-08", SCHEDULED);

        assertEquals(Map.of(TODAY, CANCELLED, FUTURE, CANCELLED, NEW, SCHEDULED, "2027-01-08", SCHEDULED),
                merge(stored, List.of(TODAY), List.of(TODAY, FUTURE), List.of(NEW, "2027-01-08")));
    }

    @Test(expected = IllegalArgumentException.class)
    public void cannotCancelAndRestoreTheSameDate() {
        merge(Map.of(FUTURE, SCHEDULED), null, List.of(FUTURE), List.of(FUTURE));
    }

    @Test
    public void patternChangeKeepsCreatedAndCancelledDates() {
        RecurrenceSchedule stored = schedule(Map.of(TODAY, SCHEDULED, FUTURE, CREATED, NEW, CANCELLED));
        RecurrencePattern pattern = new RecurrencePattern(RecurrenceData.Frequency.FORTNIGHTLY, "2027-01-08",
                "2027-01-22");
        UpdateRecurrenceSeriesRequest request = new UpdateRecurrenceSeriesRequest("series", 1L,
                List.of("2027-01-08", "2027-01-22"), null, null, null, pattern, null, null, null, null);

        assertEquals(Map.of(FUTURE, CREATED, NEW, CANCELLED, "2027-01-08", SCHEDULED, "2027-01-22", SCHEDULED),
                merge(stored, request, NOW, Duration.ZERO));
    }

    @Test
    public void limitCountsPastScheduledDatesButAllowsAnUnchangedOrReducedOversizeSchedule() {
        Map<String, RecurrenceDate> stored = new HashMap<>();
        LocalDate first = LocalDate.parse("2026-01-01");
        for (int index = 0; index < 98; index++) {
            stored.put(first.plusDays(index).toString(), SCHEDULED);
        }
        stored = merge(stored, List.of(TODAY), null, null);
        assertEquals(99, stored.size());
        try {
            merge(stored, List.of(TODAY, FUTURE), null, null);
            fail("The edit raised the count from 99 to 100");
        } catch (IllegalArgumentException expected) {
            assertEquals(99, stored.size());
        }

        stored.put(FUTURE, SCHEDULED);
        assertEquals(stored, merge(stored, null, null, null));
        assertEquals(99, merge(stored, List.of(TODAY), null, null).size());
        try {
            merge(stored, List.of(TODAY, FUTURE, NEW), null, null);
            fail("The edit raised the count from 100 to 101");
        } catch (IllegalArgumentException expected) {
            assertEquals(100, stored.size());
        }
    }

    @Test
    public void todayUsesTheSeriesZoneAtMidnight() {
        Instant justBeforeSession = Instant.parse("2027-01-05T15:58:59Z");
        Instant perthMidnight = Instant.parse("2027-01-05T16:00:00Z");
        RecurrenceSchedule stored = schedule(Map.of());
        UpdateRecurrenceSeriesRequest request = new UpdateRecurrenceSeriesRequest("series", 1L, List.of(TODAY),
                null, null, "23:59", null, null, null, null, null);

        assertEquals(Map.of(TODAY, SCHEDULED),
                merge(stored, request, justBeforeSession, Duration.ofHours(1)));
        try {
            merge(stored, request, perthMidnight, Duration.ofHours(1));
            fail("The edit added a date from the previous day in Perth");
        } catch (IllegalArgumentException expected) {
            assertEquals(Map.of(), stored.getDates());
        }
    }

    @Test(expected = IllegalArgumentException.class)
    public void cannotRestoreAPastDate() {
        merge(Map.of(PAST, CANCELLED), null, null, List.of(PAST));
    }

    @Test(expected = IllegalArgumentException.class)
    public void cannotAddADateAtItsRegistrationDeadline() {
        merge(schedule(Map.of()),
                request(List.of(TODAY), null, null, "23:00", null), NOW, Duration.ofMinutes(-30));
    }

    @Test(expected = IllegalArgumentException.class)
    public void cannotRestoreADateAfterItsDeadline() {
        merge(schedule(Map.of(TODAY, CANCELLED)),
                request(null, null, List.of(TODAY), "23:00", null), NOW, Duration.ofHours(-1));
    }

    @Test(expected = IllegalArgumentException.class)
    public void cannotAddADateAtItsStartWithAnOpenDeadline() {
        merge(schedule(Map.of()), request(List.of(TODAY), null, null, "22:30", null), NOW, Duration.ofHours(1));
    }

    @Test(expected = IllegalArgumentException.class)
    public void cannotRestoreADateAfterItsStartWithAnOpenDeadline() {
        merge(schedule(Map.of(TODAY, CANCELLED)),
                request(null, null, List.of(TODAY), "22:00", null), NOW, Duration.ofHours(1));
    }

    @Test
    public void usesTheEditedStartTimeWhenValidatingARestore() {
        RecurrenceSchedule stored = schedule(Map.of(TODAY, CANCELLED)).toBuilder().startTime("22:00").build();

        assertEquals(Map.of(TODAY, SCHEDULED), merge(stored,
                request(null, null, List.of(TODAY), "23:00", null), NOW, Duration.ZERO));
    }

    @Test
    public void rejectsInvalidCalendarDatesAndNonCanonicalDateStrings() {
        for (String invalid : List.of("2027-02-29", "2027-1-06", "2027-01-6", "2027-01-06T00:00",
                "+10000-01-01", "2027-01-06 ")) {
            assertInvalidEdit(() -> merge(Map.of(), List.of(invalid), null, null), "Accepted date " + invalid);
        }
        assertEquals(Map.of("2028-02-29", SCHEDULED),
                merge(Map.of(), List.of("2028-02-29"), null, null));
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsNullDateEntries() {
        merge(Map.of(), null, Collections.singletonList(null), null);
    }

    @Test
    public void rejectsInvalidReservedSlots() {
        for (ReservedSlot slot : Arrays.asList(null, new ReservedSlot("player@example.com", " ", 1),
                new ReservedSlot(" ", "Player", 1), new ReservedSlot("player@example.com", "Player", 0),
                new ReservedSlot("player@example.com", "Player", null))) {
            UpdateRecurrenceSeriesRequest request = new UpdateRecurrenceSeriesRequest("series", 1L, null, null, null,
                    null, null, null, null, Collections.singletonList(slot), null);
            assertInvalidEdit(() -> merge(schedule(Map.of()), request, NOW, Duration.ZERO), "Accepted slot " + slot);
        }
    }

    @Test
    public void editChecksNewReservationsAndTicketChangesAgainstReservedSlotTicketType() {
        EventTicketType general = new EventTicketType();
        general.setName("General Admission");
        general.setCapacity(6);
        general.setVacancy(6);
        EventTicketType other = new EventTicketType();
        other.setName("Other");
        other.setCapacity(4);
        other.setVacancy(4);
        NewEventData event = new NewEventData();
        event.setEventTicketTypes(Map.of("general", general, "other", other));
        RecurrenceSchedule stored = schedule(Map.of());
        List<ReservedSlot> slots = List.of(new ReservedSlot("player@example.com", "Player", 6));
        UpdateRecurrenceSeriesRequest reserve = new UpdateRecurrenceSeriesRequest("series", 1L, null, null,
                null, null, null, null, null, slots, null);
        RecurrenceSchedule reserved = RecurringEventsService.mergeSeriesSchedule(stored, reserve, NOW, event, null);
        assertEquals(slots, reserved.getReservedSlots());

        UpdateRecurrenceSeriesRequest reduceCapacity = new UpdateRecurrenceSeriesRequest("series", 2L, null,
                null, null, null, null, null, null, null,
                Map.of("eventTicketTypes", Map.of("general", Map.of("name", "General Admission", "capacity", 5, "vacancy", 5),
                        "other", Map.of("name", "Other", "capacity", 4, "vacancy", 4))));
        assertInvalidEdit(() -> RecurringEventsService.mergeSeriesSchedule(reserved, reduceCapacity, NOW, event, null),
                "Accepted a capacity reduction below the stored reservations");

        general.setCapacity(5);
        general.setVacancy(5);
        assertInvalidEdit(() -> RecurringEventsService.mergeSeriesSchedule(stored, reserve, NOW, event, null),
                "Accepted new reservations above the reserved-slot ticket type vacancy");
    }

    @Test
    public void requiresStrictHourAndMinute() {
        for (String invalid : List.of("9:00", "09:0", "09:00:00", "24:00", "13:60", "09:00Z")) {
            assertInvalidEdit(() -> merge(schedule(Map.of()),
                    request(null, null, null, invalid, null), NOW, Duration.ZERO), "Accepted start time " + invalid);
        }
        assertEquals(Map.of(), merge(schedule(Map.of()),
                request(null, null, null, "00:00", null), NOW, Duration.ZERO));
    }

    @Test
    public void createDaysBeforeMustBeBetweenZeroAnd365() {
        for (int invalid : List.of(-1, 366)) {
            assertInvalidEdit(() -> merge(schedule(Map.of()),
                    request(null, null, null, null, invalid), NOW, Duration.ZERO), "Accepted createDaysBefore " + invalid);
        }
        for (int valid : List.of(0, 365)) {
            assertEquals(Map.of(), merge(schedule(Map.of()),
                    request(null, null, null, null, valid), NOW, Duration.ZERO));
        }
    }

    private static void assertInvalidEdit(Runnable edit, String message) {
        try {
            edit.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        fail(message);
    }

    private static Map<String, RecurrenceDate> merge(Map<String, RecurrenceDate> dates, List<String> scheduled,
            List<String> cancel, List<String> restore) {
        return merge(schedule(dates), request(scheduled, cancel, restore, null, null), NOW, Duration.ZERO);
    }

    private static Map<String, RecurrenceDate> merge(RecurrenceSchedule stored, UpdateRecurrenceSeriesRequest request,
            Instant now, Duration offset) {
        NewEventData baseEvent = new NewEventData();
        Instant baseStart = RecurrenceScheduleTimes.startInstant(stored, LocalDate.parse(TODAY));
        baseEvent.setStartDate(RecurrenceScheduleTimes.toTimestamp(baseStart));
        baseEvent.setRegistrationDeadline(RecurrenceScheduleTimes.toTimestamp(baseStart.plus(offset)));
        return RecurringEventsService.mergeSeriesSchedule(stored, request, now, baseEvent, null).getDates();
    }

    private static RecurrenceSchedule schedule(Map<String, RecurrenceDate> dates) {
        return RecurrenceSchedule.builder().dates(dates).version(1L).timeZone("Australia/Perth").startTime("23:00")
                .createDaysBefore(3).build();
    }

    private static UpdateRecurrenceSeriesRequest request(List<String> scheduled, List<String> cancel,
            List<String> restore, String startTime, Integer createDaysBefore) {
        return new UpdateRecurrenceSeriesRequest("series", 1L, scheduled, cancel, restore, startTime,
                null, createDaysBefore, null, null, null);
    }
}
