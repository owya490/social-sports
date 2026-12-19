package com.functions.events.utils;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import com.functions.events.models.RecurrenceDate;
import com.functions.events.models.RecurrenceDateStatus;
import com.functions.events.models.RecurrenceSchedule;
import com.google.cloud.Timestamp;

public final class RecurrenceScheduleTimes {
    private RecurrenceScheduleTimes() {
    }

    /**
     * The start of the session on {@code date}: the series start time in the series time zone. A
     * start time that falls in the daylight saving gap moves forward by the length of the gap.
     */
    public static Instant startInstant(RecurrenceSchedule schedule, LocalDate date) {
        return ZonedDateTime.of(date, LocalTime.parse(schedule.getStartTime()), ZoneId.of(schedule.getTimeZone()))
                .toInstant();
    }

    /**
     * How long after the start the registration deadline of a session is; negative when the deadline
     * is before the start. Each session takes the offset of the series base event.
     */
    public static Duration registrationDeadlineOffset(Timestamp startDate, Timestamp registrationDeadline) {
        return Duration.between(toInstant(startDate), toInstant(registrationDeadline));
    }

    public static Instant registrationDeadline(RecurrenceSchedule schedule, LocalDate date,
            Duration registrationDeadlineOffset) {
        return startInstant(schedule, date).plus(registrationDeadlineOffset);
    }

    /**
     * A scheduled date whose registration deadline is not in the future. It will never be created.
     */
    public static boolean isExpired(RecurrenceSchedule schedule, LocalDate date, Duration registrationDeadlineOffset,
            Instant now) {
        RecurrenceDate recurrenceDate = schedule.getDates().get(date.toString());
        return recurrenceDate != null
                && recurrenceDate.getStatus() == RecurrenceDateStatus.SCHEDULED
                && !registrationDeadline(schedule, date, registrationDeadlineOffset).isAfter(now);
    }

    public static Timestamp toTimestamp(Instant instant) {
        return Timestamp.ofTimeSecondsAndNanos(instant.getEpochSecond(), instant.getNano());
    }

    private static Instant toInstant(Timestamp timestamp) {
        return Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
    }
}
