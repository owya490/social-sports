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

    /** Match the millisecond precision of the event that the cron writes. */
    public static Duration sessionDuration(Timestamp startDate, Timestamp endDate) {
        return Duration.ofMillis(endDate.toSqlTimestamp().getTime() - startDate.toSqlTimestamp().getTime());
    }

    public static Instant endInstant(RecurrenceSchedule schedule, LocalDate date, Duration duration) {
        return startInstant(schedule, date).plus(duration);
    }

    public static boolean isExpired(RecurrenceSchedule schedule, LocalDate date, Duration duration,
            Instant now) {
        RecurrenceDate recurrenceDate = schedule.getDates().get(date.toString());
        return recurrenceDate != null
                && recurrenceDate.getStatus() == RecurrenceDateStatus.SCHEDULED
                && !endInstant(schedule, date, duration).isAfter(now);
    }

    public static Timestamp toTimestamp(Instant instant) {
        return Timestamp.ofTimeSecondsAndNanos(instant.getEpochSecond(), instant.getNano());
    }
}
