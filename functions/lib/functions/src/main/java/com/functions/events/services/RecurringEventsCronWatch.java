package com.functions.events.services;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.functions.events.repositories.RecurringEventsCronRunRepository;

/**
 * Logs an ERROR when the nightly recurringEventsCron run did not finish. A run that never starts, times
 * out or crashes can log nothing, so another scheduled function must call this.
 */
public class RecurringEventsCronWatch {
    private static final Logger logger = LoggerFactory.getLogger(RecurringEventsCronWatch.class);
    // The run starts at 00:00 Sydney time and its timeout is 9 minutes.
    private static final LocalTime DEADLINE = LocalTime.of(0, 30);

    /**
     * Catches and logs each Exception, so that a failed check does not affect the caller's work. An Error
     * still reaches the caller.
     */
    public static void check(Clock clock) {
        try {
            ZonedDateTime now = clock.instant().atZone(RecurrenceScheduleCronService.CRON_ZONE);
            if (now.toLocalTime().isBefore(DEADLINE)) {
                return;
            }
            LocalDate today = now.toLocalDate();
            if (RecurringEventsCronRunRepository.claimMissedRunAlert(today)) {
                logger.error("recurringEventsCron did not finish on {} (Sydney): no completed run is recorded. "
                        + "Check the recurringEventsCron logs, then run the Cloud Scheduler job "
                        + "recurring-events-cron-job once by hand. A second run is safe.", today);
            }
        } catch (Exception e) {
            // A lasting failure logs on each call. The alert pipeline limits the texts for one error.
            logger.error("Could not check that recurringEventsCron finished", e);
        }
    }
}
