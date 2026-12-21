package com.functions.events.services;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;

import com.functions.events.models.RecurrenceDate;
import com.functions.events.models.RecurrenceDateStatus;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.utils.RecurrenceScheduleTimes;

/**
 * The recurring events cron and the invariant checker share these rules so they agree on which sessions are due.
 * Both use the time of the cron run so that a session ending before verification cannot hide a missed date.
 * Registration controls bookings. The organiser can still reopen bookings on a session that has not ended.
 */
public final class RecurringEventsCronRules {
    private static final ZoneId CRON_ZONE = ZoneId.of("Australia/Sydney");

    private RecurringEventsCronRules() {
    }

    public static LocalDate createDate(RecurrenceSchedule schedule, LocalDate date) {
        return date.minusDays(Objects.requireNonNull(schedule.getCreateDaysBefore(),
                "RecurrenceSchedule.createDaysBefore is missing"));
    }

    /**
     * The cron creates this date now: generation is on, the date is scheduled, its create date is
     * today or earlier, and the session has not ended.
     */
    public static boolean isDue(RecurrenceSchedule schedule, boolean recurrenceEnabled, LocalDate date,
            Duration duration, LocalDate today, Instant now) {
        return recurrenceEnabled
                && isScheduled(schedule, date)
                && !createDate(schedule, date).isAfter(today)
                && RecurrenceScheduleTimes.endInstant(schedule, date, duration).isAfter(now);
    }

    /**
     * A missed date on the day after its create date: the one day the cron reports it. Report an ERROR,
     * or a WARN when {@link #isExpiredAtCreate} is true.
     */
    public static boolean isFirstMissedDay(RecurrenceSchedule schedule, boolean recurrenceEnabled, LocalDate date,
            LocalDate today) {
        return recurrenceEnabled
                && isScheduled(schedule, date)
                && today.equals(createDate(schedule, date).plusDays(1));
    }

    /**
     * A session that ends by midnight Sydney time on its creation date has no creation window.
     * Report a warning because the cron could never have created it.
     */
    public static boolean isExpiredAtCreate(RecurrenceSchedule schedule, LocalDate date,
            Duration duration) {
        Instant createDayStart = createDate(schedule, date).atStartOfDay(CRON_ZONE).toInstant();
        return !RecurrenceScheduleTimes.endInstant(schedule, date, duration)
                .isAfter(createDayStart);
    }

    public static List<LocalDate> dueDates(RecurrenceSchedule schedule, boolean recurrenceEnabled,
            Duration duration, LocalDate today, Instant now) {
        return dates(schedule).stream()
                .filter(date -> isDue(schedule, recurrenceEnabled, date, duration, today, now))
                .toList();
    }

    /**
     * Pass the schedule as it is after this run created its due dates; with the schedule read before,
     * every date the run caught up would be reported.
     */
    public static List<LocalDate> firstMissedDayDates(RecurrenceSchedule schedule, boolean recurrenceEnabled,
            LocalDate today) {
        return dates(schedule).stream()
                .filter(date -> isFirstMissedDay(schedule, recurrenceEnabled, date, today))
                .toList();
    }

    /**
     * The cron moves a series to Inactive when no scheduled date can still be created. The organiser
     * can turn generation back on, so this check applies even when generation is off.
     */
    public static boolean hasDateThatCanStillBeCreated(RecurrenceSchedule schedule,
            Duration duration, Instant now) {
        return dates(schedule).stream().anyMatch(date -> isScheduled(schedule, date)
                && !RecurrenceScheduleTimes.isExpired(schedule, date, duration, now)
                && !isExpiredAtCreate(schedule, date, duration));
    }

    private static boolean isScheduled(RecurrenceSchedule schedule, LocalDate date) {
        RecurrenceDate recurrenceDate = schedule.getDates().get(date.toString());
        return recurrenceDate != null && recurrenceDate.getStatus() == RecurrenceDateStatus.SCHEDULED;
    }

    private static List<LocalDate> dates(RecurrenceSchedule schedule) {
        return schedule.getDates().keySet().stream().sorted().map(LocalDate::parse).toList();
    }
}
