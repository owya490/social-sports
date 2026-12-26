package com.functions.events.repositories;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.Test;

import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Transaction;

public class CustomEventLinksRepositoryTest {
    @Test
    public void pointLinksWritesOnlyTheLinksWhoseTargetChanges() {
        Transaction transaction = mock(Transaction.class);
        DocumentSnapshot current = link("link-current", "event-1");
        DocumentSnapshot stale = link("link-stale", "event-0");

        List<String> changed = CustomEventLinksRepository.pointLinks(List.of(current, stale), Optional.of("event-1"),
                transaction);

        assertEquals(List.of("link-stale"), changed);
        verify(transaction).update(stale.getReference(), "eventReference", "event-1");
        verifyNoMoreInteractions(transaction);
    }

    @Test
    public void pointLinksClearsTheTargetWhenThereIsNone() {
        Transaction transaction = mock(Transaction.class);
        DocumentSnapshot link = link("link-1", "event-1");

        assertEquals(List.of("link-1"), CustomEventLinksRepository.pointLinks(List.of(link), Optional.empty(),
                transaction));
        verify(transaction).update(link.getReference(), "eventReference", null);
    }

    private static DocumentSnapshot link(String id, String eventReference) {
        DocumentSnapshot link = mock(DocumentSnapshot.class);
        when(link.getId()).thenReturn(id);
        when(link.getString("eventReference")).thenReturn(eventReference);
        when(link.getReference()).thenReturn(mock(DocumentReference.class));
        return link;
    }
}
