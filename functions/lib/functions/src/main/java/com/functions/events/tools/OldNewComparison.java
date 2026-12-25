package com.functions.events.tools;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import javax.annotation.Nullable;

import com.functions.events.models.NewEventData;
import com.functions.events.models.RecurrenceData;
import com.functions.events.models.RecurrenceDate;
import com.functions.events.models.RecurrenceDateStatus;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.RecurrenceTemplate;
import com.functions.events.services.RecurringEventsCronRules;
import com.functions.events.utils.RecurrenceScheduleTimes;
import com.functions.events.verification.RecurrenceSnapshot.LiveEvent;
import com.functions.utils.TimeUtils;
import com.google.cloud.Timestamp;

/**
 * Compares, for every date that is not created yet, the session the old cron would create with the
 * session the new cron would create from the converted date map.
 */
public final class OldNewComparison {
    private static final ZoneId SYDNEY = ZoneId.of("Australia/Sydney");
    // An old instant belongs to the converted date whose start is nearest, within a daylight saving shift.
    private static final Duration MAX_PAIRING_DISTANCE = Duration.ofHours(3);
    private static final Duration REPORT_WINDOW = Duration.ofDays(90);

    private OldNewComparison() {
    }

    public enum DiffType {
        /** Both create the same session on the same day. */
        SAME,
        /** Same date, different start: the old rule steps in UTC across a daylight saving change. */
        DST_TIME_CHANGE,
        /** The old instant falls on another Sydney date than the converted date. */
        DATE_CHANGE,
        /** The old cron missed the date; the conversion marks it cancelled. Neither creates it. */
        MISSED_TO_CANCELLED,
        /** The date's create day is today and the old cron did not create it; the first new run does. */
        OPENS_AT_FIRST_RUN,
        /** The date is due on the first run but the cron cannot reserve the requested places. */
        RESERVATION_HOLD,
        /** The old cron would create it, but it has ended by the start of its create day. */
        EXPIRED_NOT_CREATED,
        /** The old cron would create a second session for a date that already has one. */
        DUPLICATE_PREVENTED,
        /** The old cron would create a session for a date that the conversion cancelled. */
        CANCELLED_NOT_CREATED,
        /** Generation is off: neither creates it now. */
        GENERATION_OFF,
        /** A monthly series that starts on the 29th to 31st; the old rule moved this date. Both keep it. */
        MONTHLY_29_31,
        /** An old instant with no converted date near it. */
        DROPPED,
        /** A scheduled date with no old instant near it. */
        ADDED
    }

    /**
     * @param date     the converted date, or null for {@link DiffType#DROPPED}
     * @param oldStart the old instant, or null for {@link DiffType#ADDED}
     * @param newStart the start the new cron gives the date, or null for {@link DiffType#DROPPED}
     */
    public record DateDiff(@Nullable String date, @Nullable Instant oldStart, @Nullable Instant newStart,
            Set<DiffType> types, boolean within90Days) {
    }

    public record MovedSession(String date, String eventId, Instant start) {
    }

    public record Comparison(List<DateDiff> diffs, List<MovedSession> movedSessions) {
    }

    /**
     * @param legacy   the series as stored before the conversion
     * @param schedule the converted date map
     * @param now      the instant of the run
     * @param active   whether the series is in an Active path
     * @param reservationBlocked whether the current inventory prevents publication
     */
    static Comparison compare(RecurrenceTemplate legacy, RecurrenceSchedule schedule,
            Map<String, LiveEvent> liveEvents, Instant now, boolean active, boolean reservationBlocked) {
        // The old cron has already run today.
        LocalDate today = now.atZone(SYDNEY).toLocalDate();
        RecurrenceData recurrenceData = legacy.getRecurrenceData();
        NewEventData eventData = legacy.getEventData();
        boolean enabled = active && Boolean.TRUE.equals(recurrenceData.getRecurrenceEnabled());
        Duration duration = RecurrenceScheduleTimes.sessionDuration(eventData.getStartDate(), eventData.getEndDate());
        Integer monthlyAnchorDay = monthlyAnchorDay(legacy);
        Set<String> createdKeys = recurrenceData.getPastRecurrences() == null
                ? Set.of() : recurrenceData.getPastRecurrences().keySet();

        Map<String, Instant> uncreated = new TreeMap<>();
        if (recurrenceData.getAllRecurrences() != null) {
            for (Timestamp timestamp : recurrenceData.getAllRecurrences()) {
                if (timestamp == null) {
                    continue;
                }
                String key = TimeUtils.getTimestampStringFromTimezone(timestamp, SYDNEY);
                if (!createdKeys.contains(key)) {
                    uncreated.putIfAbsent(key, Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos()));
                }
            }
        }

        List<DateDiff> diffs = new ArrayList<>();
        Set<String> pairedDates = new HashSet<>();
        Instant windowEnd = now.plus(REPORT_WINDOW);
        for (Instant oldStart : uncreated.values()) {
            LocalDate oldDate = oldStart.atZone(SYDNEY).toLocalDate();
            String date = nearestDate(schedule, oldStart, oldDate);
            boolean within90Days = inWindow(oldStart, now, windowEnd);
            if (date == null) {
                diffs.add(new DateDiff(null, oldStart, null, EnumSet.of(DiffType.DROPPED), within90Days));
                continue;
            }
            pairedDates.add(date);
            LocalDate newDate = LocalDate.parse(date);
            Instant newStart = RecurrenceScheduleTimes.startInstant(schedule, newDate);
            within90Days |= inWindow(newStart, now, windowEnd);
            boolean oldCreates = enabled && oldDate.minusDays(recurrenceData.getCreateDaysBefore()).isAfter(today);
            boolean newCreates = newCreates(schedule, enabled, newDate, duration, today, now);
            Set<DiffType> types = EnumSet.noneOf(DiffType.class);
            RecurrenceDateStatus status = schedule.getDates().get(date).getStatus();
            if (newCreates) {
                boolean dueAtFirstRun = !RecurringEventsCronRules.createDate(schedule, newDate).isAfter(today);
                if (!newDate.equals(oldDate) || (!oldCreates && !dueAtFirstRun)) {
                    types.add(DiffType.DATE_CHANGE);
                } else if (!newStart.truncatedTo(ChronoUnit.SECONDS).equals(oldStart.truncatedTo(ChronoUnit.SECONDS))) {
                    types.add(DiffType.DST_TIME_CHANGE);
                }
                if (dueAtFirstRun) {
                    types.add(reservationBlocked ? DiffType.RESERVATION_HOLD : DiffType.OPENS_AT_FIRST_RUN);
                }
                if (types.isEmpty()) {
                    types.add(DiffType.SAME);
                }
            } else if (oldCreates) {
                types.add(switch (status) {
                    case CREATED -> DiffType.DUPLICATE_PREVENTED;
                    case CANCELLED -> DiffType.CANCELLED_NOT_CREATED;
                    case SCHEDULED -> DiffType.EXPIRED_NOT_CREATED;
                });
            } else if (!enabled) {
                types.add(DiffType.GENERATION_OFF);
            } else if (status == RecurrenceDateStatus.CANCELLED) {
                types.add(DiffType.MISSED_TO_CANCELLED);
            } else {
                types.add(DiffType.SAME);
            }
            if (monthlyAnchorDay != null && newDate.getDayOfMonth() != monthlyAnchorDay) {
                types.add(DiffType.MONTHLY_29_31);
            }
            diffs.add(new DateDiff(date, oldStart, newStart, types, within90Days));
        }
        for (Map.Entry<String, RecurrenceDate> entry : new TreeMap<>(schedule.getDates()).entrySet()) {
            if (entry.getValue().getStatus() == RecurrenceDateStatus.SCHEDULED && !pairedDates.contains(entry.getKey())) {
                Instant newStart = RecurrenceScheduleTimes.startInstant(schedule, LocalDate.parse(entry.getKey()));
                diffs.add(new DateDiff(entry.getKey(), null, newStart, EnumSet.of(DiffType.ADDED),
                        inWindow(newStart, now, windowEnd)));
            }
        }
        return new Comparison(diffs, movedSessions(schedule, liveEvents));
    }

    private static boolean inWindow(Instant start, Instant now, Instant end) {
        return !start.isBefore(now) && start.isBefore(end);
    }

    private static boolean newCreates(RecurrenceSchedule schedule, boolean enabled, LocalDate date,
            Duration duration, LocalDate today, Instant now) {
        if (!enabled || schedule.getDates().get(date.toString()).getStatus() != RecurrenceDateStatus.SCHEDULED) {
            return false;
        }
        if (RecurringEventsCronRules.createDate(schedule, date).isAfter(today)) {
            return !RecurringEventsCronRules.isExpiredAtCreate(schedule, date, duration);
        }
        return RecurringEventsCronRules.isDue(schedule, true, date, duration, today, now);
    }

    @Nullable
    private static String nearestDate(RecurrenceSchedule schedule, Instant oldStart, LocalDate oldDate) {
        String nearest = null;
        Duration nearestDistance = MAX_PAIRING_DISTANCE;
        for (LocalDate candidate : List.of(oldDate, oldDate.minusDays(1), oldDate.plusDays(1))) {
            if (!schedule.getDates().containsKey(candidate.toString())) {
                continue;
            }
            Duration distance = Duration.between(RecurrenceScheduleTimes.startInstant(schedule, candidate), oldStart)
                    .abs();
            if (distance.compareTo(nearestDistance) < 0 || (nearest == null && distance.equals(nearestDistance))) {
                nearest = candidate.toString();
                nearestDistance = distance;
            }
        }
        return nearest;
    }

    @Nullable
    private static Integer monthlyAnchorDay(RecurrenceTemplate legacy) {
        if (legacy.getRecurrenceData().getFrequency() != RecurrenceData.Frequency.MONTHLY) {
            return null;
        }
        Timestamp start = legacy.getEventData().getStartDate();
        int day = Instant.ofEpochSecond(start.getSeconds(), start.getNanos()).atZone(SYDNEY).getDayOfMonth();
        return day >= 29 ? day : null;
    }

    private static List<MovedSession> movedSessions(RecurrenceSchedule schedule, Map<String, LiveEvent> liveEvents) {
        ZoneId zone = ZoneId.of(schedule.getTimeZone());
        List<MovedSession> moved = new ArrayList<>();
        new TreeMap<>(schedule.getDates()).forEach((date, recurrenceDate) -> {
            LiveEvent event = recurrenceDate.getEventId() == null ? null : liveEvents.get(recurrenceDate.getEventId());
            if (recurrenceDate.getStatus() == RecurrenceDateStatus.CREATED && event != null && event.startDate() != null
                    && !event.startDate().atZone(zone).toLocalDate().toString().equals(date)) {
                moved.add(new MovedSession(date, event.eventId(), event.startDate()));
            }
        });
        return List.copyOf(moved);
    }
}
