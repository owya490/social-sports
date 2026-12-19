package com.functions.events.services;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.Test;

import com.functions.events.services.RecurrenceCustomLinkResolver.Session;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Transaction;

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
    public void pointLinksWritesOnlyTheLinksWhoseTargetChanges() {
        Transaction transaction = mock(Transaction.class);
        DocumentSnapshot current = link("link-current", "event-1");
        DocumentSnapshot stale = link("link-stale", "event-0");

        List<String> changed = RecurrenceCustomLinkResolver.pointLinks(List.of(current, stale), Optional.of("event-1"),
                transaction);

        assertEquals(List.of("link-stale"), changed);
        verify(transaction).update(stale.getReference(), "eventReference", "event-1");
        verifyNoMoreInteractions(transaction);
    }

    @Test
    public void pointLinksClearsTheTargetWhenThereIsNone() {
        Transaction transaction = mock(Transaction.class);
        DocumentSnapshot link = link("link-1", "event-1");

        assertEquals(List.of("link-1"), RecurrenceCustomLinkResolver.pointLinks(List.of(link), Optional.empty(),
                transaction));
        verify(transaction).update(link.getReference(), "eventReference", null);
    }

    private static Session session(String date, String eventId, String start) {
        return new Session(date, eventId, Instant.parse(start));
    }

    private static DocumentSnapshot link(String id, String eventReference) {
        DocumentSnapshot link = mock(DocumentSnapshot.class);
        when(link.getId()).thenReturn(id);
        when(link.getString("eventReference")).thenReturn(eventReference);
        when(link.getReference()).thenReturn(mock(DocumentReference.class));
        return link;
    }
}
