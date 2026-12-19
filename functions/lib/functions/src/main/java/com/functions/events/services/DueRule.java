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
 * Decides what the cron does with each date of a series. {@code today} is the Sydney date of the cron
 * run and {@code now} its instant; both come from the caller, so the rule reads no clock.
 * {@code registrationDeadlineOffset} is {@link RecurrenceScheduleTimes#registrationDeadlineOffset} of
 * the series base event.
 */
public final class DueRule {
    private static final ZoneId CRON_ZONE = ZoneId.of("Australia/Sydney");

    private DueRule() {
    }

    public static LocalDate createDate(RecurrenceSchedule schedule, LocalDate date) {
        return date.minusDays(Objects.requireNonNull(schedule.getCreateDaysBefore(),
                "RecurrenceSchedule.createDaysBefore is missing"));
    }

    /**
     * The cron creates this date now: generation is on, the date is scheduled, its create date is
     * today or earlier, and its registration deadline is still in the future.
     */
    public static boolean isDue(RecurrenceSchedule schedule, boolean recurrenceEnabled, LocalDate date,
            Duration registrationDeadlineOffset, LocalDate today, Instant now) {
        return recurrenceEnabled
                && isScheduled(schedule, date)
                && !createDate(schedule, date).isAfter(today)
                && RecurrenceScheduleTimes.registrationDeadline(schedule, date, registrationDeadlineOffset).isAfter(now);
    }

    /**
     * A scheduled date whose registration deadline is not in the future. It is never created and
     * counts as finished.
     */
    public static boolean isExpired(RecurrenceSchedule schedule, LocalDate date, Duration registrationDeadlineOffset,
            Instant now) {
        return RecurrenceScheduleTimes.isExpired(schedule, date, registrationDeadlineOffset, now);
    }

    /**
     * Generation is on and the date is still scheduled after its create date. Evaluate it after the
     * cron run has created the due dates, so a date that the run caught up is not missed.
     */
    public static boolean isMissed(RecurrenceSchedule schedule, boolean recurrenceEnabled, LocalDate date,
            LocalDate today) {
        return recurrenceEnabled && isScheduled(schedule, date) && today.isAfter(createDate(schedule, date));
    }

    /**
     * A missed date on the day after its create date: the one day the cron reports it. Report an ERROR,
     * or a WARN when {@link #isExpiredAtCreate} is true.
     */
    public static boolean isFirstMissedDay(RecurrenceSchedule schedule, boolean recurrenceEnabled, LocalDate date,
            LocalDate today) {
        return isMissed(schedule, recurrenceEnabled, date, today)
                && today.equals(createDate(schedule, date).plusDays(1));
    }

    /**
     * The registration deadline had passed when the cron started on the create date, so the cron could
     * never create this date. A first missed day of such a date is a WARN, not an ERROR, because no
     * cron fault caused it.
     */
    public static boolean isExpiredAtCreate(RecurrenceSchedule schedule, LocalDate date,
            Duration registrationDeadlineOffset) {
        Instant createDayStart = createDate(schedule, date).atStartOfDay(CRON_ZONE).toInstant();
        return !RecurrenceScheduleTimes.registrationDeadline(schedule, date, registrationDeadlineOffset)
                .isAfter(createDayStart);
    }

    public static List<LocalDate> dueDates(RecurrenceSchedule schedule, boolean recurrenceEnabled,
            Duration registrationDeadlineOffset, LocalDate today, Instant now) {
        return dates(schedule).stream()
                .filter(date -> isDue(schedule, recurrenceEnabled, date, registrationDeadlineOffset, today, now))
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
     * Whether a scheduled date is not yet expired. The cron moves a series to Inactive only when none is
     * left. Generation being off does not matter: the organiser can turn it back on.
     */
    public static boolean hasDateThatCanStillBeCreated(RecurrenceSchedule schedule,
            Duration registrationDeadlineOffset, Instant now) {
        return dates(schedule).stream().anyMatch(date -> isScheduled(schedule, date)
                && !isExpired(schedule, date, registrationDeadlineOffset, now));
    }

    private static boolean isScheduled(RecurrenceSchedule schedule, LocalDate date) {
        RecurrenceDate recurrenceDate = schedule.getDates().get(date.toString());
        return recurrenceDate != null && recurrenceDate.getStatus() == RecurrenceDateStatus.SCHEDULED;
    }

    private static List<LocalDate> dates(RecurrenceSchedule schedule) {
        return schedule.getDates().keySet().stream().sorted().map(LocalDate::parse).toList();
    }
}
