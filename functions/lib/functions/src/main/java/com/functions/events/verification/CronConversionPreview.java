package com.functions.events.verification;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.functions.events.models.NewEventData;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.RecurrenceTemplate;
import com.functions.events.services.OldFieldProjection;
import com.functions.events.services.RecurrenceScheduleConversion;
import com.functions.events.utils.RecurrenceScheduleTimes;
import com.functions.events.verification.RecurrenceSnapshot.SeriesCopy;

/**
 * Converts, in memory, every series that is not converted yet, as the first cron run after the
 * release does: one write sets {@code schedule} and rewrites {@code allRecurrences} and
 * {@code pastRecurrences} from it. A held series stays as it is.
 */
public final class CronConversionPreview {
    private CronConversionPreview() {
    }

    /**
     * @param converted   the snapshot after the conversion
     * @param conversions the conversion result of each series that was not converted, by series ID
     */
    public record Preview(RecurrenceSnapshot converted, Map<String, RecurrenceScheduleConversion.Result> conversions) {
    }

    /**
     * @param cronRun the instant of the cron run that converts; its Sydney date is "today"
     */
    public static Preview apply(RecurrenceSnapshot snapshot, Instant cronRun) {
        LocalDate today = cronRun.atZone(RecurrenceInvariantCheck.SYDNEY).toLocalDate();
        Map<String, List<SeriesCopy>> series = new HashMap<>(snapshot.series());
        Map<String, RecurrenceScheduleConversion.Result> conversions = new HashMap<>();
        for (Map.Entry<String, List<SeriesCopy>> entry : snapshot.series().entrySet()) {
            List<SeriesCopy> copies = entry.getValue();
            if (copies.stream().anyMatch(copy -> copy.schedule() != null)) {
                continue;
            }
            List<RecurrenceTemplate> templates = copies.stream().map(SeriesCopy::template).toList();
            RecurrenceScheduleConversion.Result result;
            try {
                result = RecurrenceScheduleConversion.convert(templates,
                        RecurrenceInvariantCheck.sessionLocations(snapshot, templates), today);
            } catch (RuntimeException e) {
                // The check runs the conversion again and reports the failure.
                continue;
            }
            conversions.put(entry.getKey(), result);
            if (!result.isHeld()) {
                SeriesCopy copy = copies.get(0);
                series.put(entry.getKey(), List.of(new SeriesCopy(copy.path(),
                        withProjectedOldFields(copy.template(), result.schedule(), cronRun), result.schedule())));
            }
        }
        RecurrenceSnapshot converted = new RecurrenceSnapshot(series, snapshot.liveEvents(),
                snapshot.deletedEventIds(), snapshot.eventsMetadataIds(), snapshot.customLinks());
        return new Preview(converted, conversions);
    }

    private static RecurrenceTemplate withProjectedOldFields(RecurrenceTemplate template, RecurrenceSchedule schedule,
            Instant cronRun) {
        NewEventData eventData = template.getEventData();
        if (eventData.getRegistrationDeadline() == null) {
            // Without a deadline the cron cannot write the series; the check reports it as invalid.
            return template;
        }
        Duration offset = RecurrenceScheduleTimes.registrationDeadlineOffset(eventData.getStartDate(),
                eventData.getRegistrationDeadline());
        OldFieldProjection.OldFields oldFields = OldFieldProjection.project(schedule, offset, cronRun);
        return template.toBuilder()
                .recurrenceData(template.getRecurrenceData().toBuilder()
                        .allRecurrences(oldFields.allRecurrences())
                        .pastRecurrences(oldFields.pastRecurrences())
                        .build())
                .build();
    }
}
