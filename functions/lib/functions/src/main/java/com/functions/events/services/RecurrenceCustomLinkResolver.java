package com.functions.events.services;

import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Transaction;

/**
 * Decides which session a custom link of a series opens. The cron, a cancel and a link save all use
 * this one rule, so a link never depends on which of them ran last.
 */
public final class RecurrenceCustomLinkResolver {
    private static final String EVENT_REFERENCE = "eventReference";

    // Equal starts are ordered by date and event ID so that every caller picks the same session.
    private static final Comparator<Session> BY_START = Comparator.comparing(Session::start)
            .thenComparing(Session::date)
            .thenComparing(Session::eventId);

    private RecurrenceCustomLinkResolver() {
    }

    /**
     * A created session of the series that is not cancelled and whose event is live.
     *
     * @param date  the date key of the session in the series date map
     * @param start the actual start of the event, which the organiser may have moved
     */
    public record Session(String date, String eventId, Instant start) {
        public Session {
            Objects.requireNonNull(date, "date");
            Objects.requireNonNull(eventId, "eventId");
            Objects.requireNonNull(start, "start");
        }
    }

    /**
     * The next session that has not started at {@code now}; else the latest session; else empty,
     * which means the link has no target.
     */
    public static Optional<String> resolveTarget(Collection<Session> sessions, Instant now) {
        Optional<Session> next = sessions.stream()
                .filter(session -> session.start().isAfter(now))
                .min(BY_START);
        if (next.isPresent()) {
            return next.map(Session::eventId);
        }
        return sessions.stream().max(BY_START).map(Session::eventId);
    }

    /**
     * Points each link to {@code target}, or clears its target when it is empty. Writes only the links
     * whose target changes.
     *
     * @return the document IDs of the links that changed
     */
    public static List<String> pointLinks(List<DocumentSnapshot> links, Optional<String> target,
            Transaction transaction) {
        String eventReference = target.orElse(null);
        return links.stream()
                .filter(link -> !Objects.equals(link.getString(EVENT_REFERENCE), eventReference))
                .map(link -> {
                    transaction.update(link.getReference(), EVENT_REFERENCE, eventReference);
                    return link.getId();
                })
                .toList();
    }
}
