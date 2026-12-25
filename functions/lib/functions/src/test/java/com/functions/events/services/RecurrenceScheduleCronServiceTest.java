package com.functions.events.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

import com.functions.events.models.EventTicketType;
import com.functions.events.models.NewEventData;
import com.functions.events.models.RecurrenceDate;
import com.functions.events.models.RecurrenceDateStatus;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.RecurrenceSessionEventData;
import com.functions.events.repositories.EventsRepository.StoredEvent;
import com.functions.events.services.RecurrenceCustomLinkResolver.Session;
import com.functions.utils.JavaUtils;
import com.google.cloud.Timestamp;

public class RecurrenceScheduleCronServiceTest {
    private static final LocalDate DATE = LocalDate.of(2027, 4, 12);

    @Test
    public void sessionEventCopiesTheBaseEventAtTheDateStartTimeAcrossDaylightSaving() {
        // The base event starts at 19:00 AEDT (UTC+11); 12 April 2027 is in AEST (UTC+10).
        NewEventData base = baseEvent();

        RecurrenceSessionEventData event = RecurrenceScheduleCronService.sessionEvent(base, schedule(Map.of()), DATE,
                "series-1");

        assertEquals(Timestamp.parseTimestamp("2027-04-12T09:00:00Z"), event.getStartDate());
        assertEquals(Timestamp.parseTimestamp("2027-04-12T11:30:00Z"), event.getEndDate());
        assertEquals(Timestamp.parseTimestamp("2027-04-12T08:00:00Z"), event.getRegistrationDeadline());
        assertEquals("series-1", event.getRecurrenceTemplateId());
        assertEquals("2027-04-12", event.getRecurrenceDate());

        NewEventData expected = JavaUtils.deepCopy(base, NewEventData.class);
        expected.setStartDate(event.getStartDate());
        expected.setEndDate(event.getEndDate());
        expected.setRegistrationDeadline(event.getRegistrationDeadline());
        assertEquals(expected, JavaUtils.objectMapper.convertValue(event, NewEventData.class));
    }

    @Test
    public void sessionEventDoesNotShareTicketTypesWithTheBaseEvent() {
        NewEventData base = baseEvent();

        RecurrenceSessionEventData event = RecurrenceScheduleCronService.sessionEvent(base, schedule(Map.of()), DATE,
                "series-1");
        event.getEventTicketTypes().get("ga").setVacancy(0);

        assertEquals(Integer.valueOf(10), base.getEventTicketTypes().get("ga").getVacancy());
    }

    @Test
    public void markCreatedSetsTheEventIdAndIncreasesTheVersion() {
        RecurrenceSchedule schedule = schedule(Map.of("2027-04-12", scheduled(), "2027-04-19", scheduled()));

        RecurrenceSchedule updated = RecurrenceScheduleCronService.markCreated(schedule, DATE, "event-1");

        assertEquals(created("event-1"), updated.getDates().get("2027-04-12"));
        assertEquals(scheduled(), updated.getDates().get("2027-04-19"));
        assertEquals(Long.valueOf(4), updated.getVersion());
        assertEquals(scheduled(), schedule.getDates().get("2027-04-12"));
    }

    @Test
    public void cancelDeletedSessionsCancelsOnlyCreatedDatesWhoseEventIsDeletedAndNotLive() {
        RecurrenceSchedule schedule = schedule(Map.of(
                "2027-04-05", created("deleted"),
                "2027-04-12", created("live"),
                "2027-04-19", created("both"),
                "2027-04-26", created("missing"),
                "2027-05-03", scheduled()));
        Map<String, StoredEvent> stored = Map.of(
                "deleted", new StoredEvent(null, false, true),
                "live", new StoredEvent(Timestamp.now(), true, false),
                "both", new StoredEvent(Timestamp.now(), true, true));

        RecurrenceSchedule reconciled = RecurrenceScheduleCronService.cancelDeletedSessions(schedule, stored);

        assertEquals(RecurrenceDate.builder().status(RecurrenceDateStatus.CANCELLED).eventId("deleted").build(),
                reconciled.getDates().get("2027-04-05"));
        assertEquals(created("live"), reconciled.getDates().get("2027-04-12"));
        assertEquals(created("both"), reconciled.getDates().get("2027-04-19"));
        assertEquals(created("missing"), reconciled.getDates().get("2027-04-26"));
        assertEquals(scheduled(), reconciled.getDates().get("2027-05-03"));
        assertEquals(schedule.getVersion(), reconciled.getVersion());
    }

    @Test
    public void linkSessionsUseTheActualStartOfLiveEventsAndTheNewSessionFromMemory() {
        RecurrenceSchedule schedule = schedule(Map.of(
                "2027-04-05", created("moved"),
                "2027-04-12", created("new"),
                "2027-04-19", created("deleted"),
                "2027-04-26", RecurrenceDate.builder().status(RecurrenceDateStatus.CANCELLED).eventId("old").build()));
        Timestamp moved = Timestamp.parseTimestamp("2027-04-07T09:00:00Z");
        Map<String, StoredEvent> stored = Map.of(
                "moved", new StoredEvent(moved, true, false),
                "deleted", new StoredEvent(null, false, true));
        Timestamp newStart = Timestamp.parseTimestamp("2027-04-12T09:00:00Z");

        List<Session> sessions = RecurrenceScheduleCronService.linkSessions(schedule, stored, DATE, newStart);

        assertEquals(Map.of("moved", Instant.parse("2027-04-07T09:00:00Z"), "new", Instant.parse("2027-04-12T09:00:00Z")),
                sessions.stream().collect(java.util.stream.Collectors.toMap(Session::eventId, Session::start)));
    }

    @Test
    public void missedReportIsAheadWhileAScheduledDateHasItsCreateDateTodayOrLater() {
        // createDaysBefore 2: 2027-04-12 has create date 2027-04-10.
        RecurrenceSchedule schedule = schedule(Map.of("2027-04-12", scheduled(), "2027-04-05", created("event-1")));

        assertTrue(RecurrenceScheduleCronService.hasMissedReportAhead(schedule, true, LocalDate.of(2027, 4, 10)));
        assertFalse(RecurrenceScheduleCronService.hasMissedReportAhead(schedule, true, LocalDate.of(2027, 4, 11)));
        assertFalse(RecurrenceScheduleCronService.hasMissedReportAhead(schedule, false, LocalDate.of(2027, 4, 10)));
    }

    private static NewEventData baseEvent() {
        NewEventData data = new NewEventData();
        data.setStartDate(Timestamp.parseTimestamp("2027-02-15T08:00:00Z"));
        data.setEndDate(Timestamp.parseTimestamp("2027-02-15T10:30:00Z"));
        data.setRegistrationDeadline(Timestamp.parseTimestamp("2027-02-15T07:00:00Z"));
        data.setName("Weekly Social");
        data.setLocation("Sydney Park NSW 2043, Australia");
        data.setOrganiserId("organiser-1");
        data.setIsActive(true);
        data.setIsPrivate(false);
        data.setPaused(true);
        data.setEventTags(List.of("volleyball"));
        EventTicketType ga = new EventTicketType();
        ga.setId("ga");
        ga.setName("General Admission");
        ga.setPrice(1500);
        ga.setCapacity(20);
        ga.setVacancy(10);
        Map<String, EventTicketType> ticketTypes = new HashMap<>();
        ticketTypes.put("ga", ga);
        data.setEventTicketTypes(ticketTypes);
        return data;
    }

    private static RecurrenceSchedule schedule(Map<String, RecurrenceDate> dates) {
        return RecurrenceSchedule.builder()
                .dates(new HashMap<>(dates))
                .startTime("19:00")
                .timeZone("Australia/Sydney")
                .createDaysBefore(2)
                .version(3L)
                .build();
    }

    private static RecurrenceDate scheduled() {
        return RecurrenceDate.builder().status(RecurrenceDateStatus.SCHEDULED).build();
    }

    private static RecurrenceDate created(String eventId) {
        return RecurrenceDate.builder().status(RecurrenceDateStatus.CREATED).eventId(eventId).build();
    }
}
