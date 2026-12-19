package com.functions.events.services;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.functions.events.models.RecurrenceDate;
import com.functions.events.models.RecurrenceDateStatus;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.utils.RecurrenceScheduleTimes;
import com.functions.utils.TimeUtils;
import com.google.cloud.Timestamp;

/**
 * Computes {@code allRecurrences} and {@code pastRecurrences} from a {@link RecurrenceSchedule}, so
 * that the old cron, after a rollback, creates exactly the scheduled dates and skips the rest.
 */
public final class OldFieldProjection {
    private static final ZoneId OLD_KEY_ZONE = ZoneId.of("Australia/Sydney");

    private OldFieldProjection() {
    }

    public record OldFields(List<Timestamp> allRecurrences, Map<String, String> pastRecurrences) {
    }

    /**
     * @param registrationDeadlineOffset see {@link RecurrenceScheduleTimes#registrationDeadlineOffset}
     * @param now                        expired dates are left out as of this instant
     */
    public static OldFields project(RecurrenceSchedule schedule, Duration registrationDeadlineOffset, Instant now) {
        List<Timestamp> allRecurrences = new ArrayList<>();
        Map<String, String> pastRecurrences = new HashMap<>();
        for (Map.Entry<String, RecurrenceDate> entry : new TreeMap<>(schedule.getDates()).entrySet()) {
            LocalDate date = LocalDate.parse(entry.getKey());
            RecurrenceDate recurrenceDate = entry.getValue();
            Timestamp start = RecurrenceScheduleTimes.toTimestamp(RecurrenceScheduleTimes.startInstant(schedule, date));
            if (recurrenceDate.getStatus() == RecurrenceDateStatus.CREATED) {
                if (recurrenceDate.getEventId() == null) {
                    throw new IllegalStateException("Created date " + date + " has no event ID");
                }
                allRecurrences.add(start);
                // The old cron skips an instant whose key, in this format, is already present.
                pastRecurrences.put(TimeUtils.getTimestampStringFromTimezone(start, OLD_KEY_ZONE),
                        recurrenceDate.getEventId());
            } else if (recurrenceDate.getStatus() == RecurrenceDateStatus.SCHEDULED
                    && !RecurrenceScheduleTimes.isExpired(schedule, date, registrationDeadlineOffset, now)) {
                allRecurrences.add(start);
            }
        }
        return new OldFields(allRecurrences, pastRecurrences);
    }
}
