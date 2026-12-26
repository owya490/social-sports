package com.functions.events.services;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.functions.events.models.RecurrenceDateStatus;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.repositories.EventsRepository.StoredEvent;
import com.google.cloud.Timestamp;

/**
 * Decides which session a custom link of a series opens. The cron, a cancel and a link save all use
 * this one rule, so a link never depends on which of them ran last.
 */
public final class RecurrenceCustomLinkResolver {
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

    static Set<String> createdEventIds(RecurrenceSchedule schedule) {
        Set<String> eventIds = new HashSet<>();
        schedule.getDates().values().forEach(recurrenceDate -> {
            if (recurrenceDate.getStatus() == RecurrenceDateStatus.CREATED && recurrenceDate.getEventId() != null) {
                eventIds.add(recurrenceDate.getEventId());
            }
        });
        return eventIds;
    }

    /**
     * The created sessions that a custom link can open: live events, at their actual start. A session
     * created in this transaction is not written yet, so {@code newDate} and {@code newStart} give it.
     */
    static List<Session> linkSessions(RecurrenceSchedule schedule, Map<String, StoredEvent> storedEvents,
            LocalDate newDate, Timestamp newStart) {
        List<Session> sessions = new ArrayList<>();
        schedule.getDates().forEach((date, recurrenceDate) -> {
            if (recurrenceDate.getStatus() != RecurrenceDateStatus.CREATED || recurrenceDate.getEventId() == null) {
                return;
            }
            if (newDate != null && date.equals(newDate.toString())) {
                sessions.add(new Session(date, recurrenceDate.getEventId(), toInstant(newStart)));
                return;
            }
            StoredEvent stored = storedEvents.get(recurrenceDate.getEventId());
            if (stored != null && stored.hasEventCopy() && stored.startDate() != null) {
                sessions.add(new Session(date, recurrenceDate.getEventId(), toInstant(stored.startDate())));
            }
        });
        return sessions;
    }

    private static Instant toInstant(Timestamp timestamp) {
        return Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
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
}
