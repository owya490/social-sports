package com.functions.events.services;

import static org.junit.Assert.assertEquals;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.Test;

import com.functions.events.models.RecurrenceDate;
import com.functions.events.models.RecurrenceDateStatus;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.repositories.EventsRepository.StoredEvent;
import com.functions.events.services.RecurrenceCustomLinkResolver.Session;
import com.google.cloud.Timestamp;

public class RecurrenceCustomLinkResolverTest {
    private static final Instant NOW = Instant.parse("2027-02-22T13:00:00Z");

    @Test
    public void opensTheNextSessionThatHasNotStartedByItsActualStart() {
        List<Session> sessions = List.of(
                session("2027-02-15", "past", "2027-02-15T08:00:00Z"),
                session("2027-03-08", "later", "2027-03-08T08:00:00Z"),
                // Moved by the organiser to before the 8 March session.
                session("2027-03-15", "moved-earlier", "2027-03-01T08:00:00Z"));

        assertEquals(Optional.of("moved-earlier"), RecurrenceCustomLinkResolver.resolveTarget(sessions, NOW));
    }

    @Test
    public void keepsASessionThatStartedThisEveningOnlyWhenNoSessionIsAhead() {
        Session thisEvening = session("2027-02-22", "this-evening", "2027-02-22T08:00:00Z");

        assertEquals(Optional.of("next"), RecurrenceCustomLinkResolver.resolveTarget(
                List.of(thisEvening, session("2027-03-01", "next", "2027-03-01T08:00:00Z")), NOW));
        assertEquals(Optional.of("this-evening"), RecurrenceCustomLinkResolver.resolveTarget(List.of(
                session("2027-02-15", "older", "2027-02-15T08:00:00Z"), thisEvening), NOW));
    }

    @Test
    public void aSessionStartingExactlyNowHasStarted() {
        assertEquals(Optional.of("now"), RecurrenceCustomLinkResolver.resolveTarget(List.of(
                session("2027-02-15", "older", "2027-02-15T08:00:00Z"),
                session("2027-02-22", "now", NOW.toString())), NOW));
    }

    @Test
    public void equalStartsPickTheSameSessionWhateverTheOrder() {
        Session first = session("2027-03-01", "event-a", "2027-03-01T08:00:00Z");
        Session second = session("2027-03-08", "event-b", "2027-03-01T08:00:00Z");

        assertEquals(Optional.of("event-a"), RecurrenceCustomLinkResolver.resolveTarget(List.of(first, second), NOW));
        assertEquals(Optional.of("event-a"), RecurrenceCustomLinkResolver.resolveTarget(List.of(second, first), NOW));
    }

    @Test
    public void noSessionMeansNoTarget() {
        assertEquals(Optional.empty(), RecurrenceCustomLinkResolver.resolveTarget(List.of(), NOW));
    }

    @Test
    public void linkSessionsUseTheActualStartOfLiveEventsAndTheNewSessionFromMemory() {
        RecurrenceSchedule schedule = RecurrenceSchedule.builder().dates(Map.of(
                "2027-04-05", created("moved"),
                "2027-04-12", created("new"),
                "2027-04-19", created("deleted"),
                "2027-04-26", RecurrenceDate.builder().status(RecurrenceDateStatus.CANCELLED).eventId("old").build())).build();
        Timestamp moved = Timestamp.parseTimestamp("2027-04-07T09:00:00Z");
        Map<String, StoredEvent> stored = Map.of(
                "moved", new StoredEvent(moved, true, false),
                "deleted", new StoredEvent(null, false, true));
        Timestamp newStart = Timestamp.parseTimestamp("2027-04-12T09:00:00Z");

        List<Session> sessions = RecurrenceCustomLinkResolver.linkSessions(
                schedule, stored, LocalDate.of(2027, 4, 12), newStart);

        assertEquals(Map.of("moved", Instant.parse("2027-04-07T09:00:00Z"), "new", Instant.parse("2027-04-12T09:00:00Z")),
                sessions.stream().collect(java.util.stream.Collectors.toMap(Session::eventId, Session::start)));
    }

    private static RecurrenceDate created(String eventId) {
        return RecurrenceDate.builder().status(RecurrenceDateStatus.CREATED).eventId(eventId).build();
    }

    private static Session session(String date, String eventId, String start) {
        return new Session(date, eventId, Instant.parse(start));
    }
}
