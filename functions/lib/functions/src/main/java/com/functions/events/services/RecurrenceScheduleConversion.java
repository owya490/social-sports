package com.functions.events.services;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import com.functions.events.models.NewEventData;
import com.functions.events.models.RecurrenceData;
import com.functions.events.models.RecurrenceDate;
import com.functions.events.models.RecurrenceDateStatus;
import com.functions.events.models.RecurrencePattern;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.RecurrenceTemplate;
import com.functions.utils.TimeUtils;
import com.google.cloud.Timestamp;

/**
 * Converts a series that stores a rule ({@code allRecurrences} and {@code pastRecurrences}) into a
 * {@link RecurrenceSchedule}. It reads plain inputs and writes nothing, so the caller decides what
 * to store.
 */
public final class RecurrenceScheduleConversion {
    static final ZoneId SYDNEY = ZoneId.of("Australia/Sydney");
    private static final DateTimeFormatter PAST_RECURRENCE_KEY_FORMAT =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss O", Locale.ROOT).withResolverStyle(ResolverStyle.STRICT);
    private static final Duration DAYLIGHT_SAVING_SHIFT = Duration.ofHours(1);
    private static final long FIRST_VERSION = 1L;

    // Google Places addresses end in "<state> <postcode>, Australia". Only the end of the text is
    // read, because the place name in front of it is free text.
    private static final Pattern AUSTRALIAN_STATE = Pattern.compile(
            "(?:^|[\\s,])(NSW|ACT|VIC|TAS|SA|QLD|WA|NT|New South Wales|Australian Capital Territory"
                    + "|Victoria|Tasmania|South Australia|Queensland|Western Australia|Northern Territory)"
                    + "(?:\\s+\\d{4})?\\s*,\\s*Australia\\s*$");
    private static final List<String> DAYLIGHT_SAVING_STATES = List.of(
            "NSW", "ACT", "VIC", "TAS", "SA",
            "New South Wales", "Australian Capital Territory", "Victoria", "Tasmania", "South Australia");
    // Lord Howe Island is in NSW but shifts its clocks by 30 minutes, so Sydney time does not fit it.
    private static final Pattern LORD_HOWE_ISLAND = Pattern.compile("Lord Howe Island|\\bNSW\\s+2898\\b");

    private RecurrenceScheduleConversion() {
    }

    public enum SessionLocation {
        /** In Events, Active or InActive. */
        LIVE,
        /** In DeletedEvents. */
        DELETED
    }

    public enum HoldReason {
        MULTIPLE_COPIES,
        TWO_SESSIONS_ON_ONE_DATE,
        NO_DAYLIGHT_SAVING,
        START_TIME_MISMATCH,
        DRIFT_ACROSS_MIDNIGHT,
        MISSING_SESSION,
        INVALID_DATA,
        OLD_FIELDS_CHANGED
    }

    public static Optional<String> oldFieldsChanged(RecurrenceTemplate template, RecurrenceSchedule schedule) {
        RecurrenceData recurrenceData = template.getRecurrenceData();
        Map<String, String> pastRecurrences = recurrenceData == null ? null : recurrenceData.getPastRecurrences();
        if (pastRecurrences == null || pastRecurrences.isEmpty()) {
            return Optional.empty();
        }
        Set<String> createdEventIds = new HashSet<>();
        for (RecurrenceDate date : schedule.getDates().values()) {
            if (date.getStatus() == RecurrenceDateStatus.CREATED && date.getEventId() != null) {
                createdEventIds.add(date.getEventId());
            }
        }
        // Start-time edits can change a recurrence key without changing the session it names.
        for (Map.Entry<String, String> entry : pastRecurrences.entrySet()) {
            if (!createdEventIds.contains(entry.getValue())) {
                return Optional.of("pastRecurrences entry " + entry.getKey() + " names event "
                        + entry.getValue() + " with no CREATED date in the schedule");
            }
        }
        return Optional.empty();
    }

    public record Result(RecurrenceSchedule schedule, HoldReason holdReason, String holdDetail) {
        static Result converted(RecurrenceSchedule schedule) {
            return new Result(schedule, null, null);
        }

        static Result held(HoldReason reason, String detail) {
            return new Result(null, reason, detail);
        }

        public boolean isHeld() {
            return holdReason != null;
        }
    }

    /**
     * @param copies   the series document from each of the four paths where it exists
     * @param sessions where each event named in {@code pastRecurrences} is, by event ID; leave out
     *                 an event that is in neither Events nor DeletedEvents
     * @param today    the Sydney date of the cron run that converts the series
     */
    public static Result convert(List<RecurrenceTemplate> copies, Map<String, SessionLocation> sessions,
            LocalDate today) {
        if (copies.isEmpty()) {
            throw new IllegalArgumentException("A series must have at least one copy to convert");
        }
        if (copies.size() > 1) {
            return Result.held(HoldReason.MULTIPLE_COPIES, copies.size() + " copies");
        }
        RecurrenceTemplate template = copies.get(0);
        NewEventData eventData = template.getEventData();
        RecurrenceData recurrenceData = template.getRecurrenceData();
        if (eventData == null || eventData.getStartDate() == null || recurrenceData == null
                || recurrenceData.getCreateDaysBefore() == null) {
            return Result.held(HoldReason.INVALID_DATA,
                    "eventData, eventData.startDate, recurrenceData or createDaysBefore is missing");
        }
        if (!isInDaylightSavingState(eventData.getLocation())) {
            return Result.held(HoldReason.NO_DAYLIGHT_SAVING, "location: " + eventData.getLocation());
        }

        List<PastRecurrence> pastRecurrences = new ArrayList<>();
        Set<String> pastEventIds = new HashSet<>();
        Map<String, String> pastRecurrenceMap = recurrenceData.getPastRecurrences() == null
                ? Map.of() : recurrenceData.getPastRecurrences();
        for (Map.Entry<String, String> entry : pastRecurrenceMap.entrySet()) {
            OffsetDateTime keyTime;
            try {
                keyTime = OffsetDateTime.parse(entry.getKey(), PAST_RECURRENCE_KEY_FORMAT);
            } catch (DateTimeParseException e) {
                return Result.held(HoldReason.INVALID_DATA, "pastRecurrences key: " + entry.getKey());
            }
            SessionLocation location = entry.getValue() == null ? null : sessions.get(entry.getValue());
            if (location == null) {
                return Result.held(HoldReason.MISSING_SESSION, "event " + entry.getValue() + " for " + entry.getKey());
            }
            if (!pastEventIds.add(entry.getValue())) {
                return Result.held(HoldReason.INVALID_DATA, "event " + entry.getValue() + " has more than one key");
            }
            pastRecurrences.add(new PastRecurrence(entry.getKey(), keyTime.toInstant(), entry.getValue(), location));
        }
        pastRecurrences.sort(Comparator.comparing(PastRecurrence::keyInstant));

        // Keys and allRecurrences are compared at whole seconds, as the old key format is.
        Instant seriesStart = eventData.getStartDate().toSqlTimestamp().toInstant().truncatedTo(ChronoUnit.SECONDS);
        ZoneOffset seriesOffset = SYDNEY.getRules().getOffset(seriesStart);
        LocalTime seriesUtcTime = seriesStart.atZone(ZoneOffset.UTC).toLocalTime();
        LocalTime seriesStartTime = seriesStart.atZone(SYDNEY).toLocalTime();
        LocalTime startTime = seriesStartTime;
        if (!pastRecurrences.isEmpty()) {
            PastRecurrence latest = pastRecurrences.get(pastRecurrences.size() - 1);
            LocalTime latestStartTime = latest.keyInstant().atZone(SYDNEY).toLocalTime();
            // The old rule steps in UTC, so a daylight saving change alone keeps the UTC time of day.
            boolean onlyDaylightSavingShift = latest.keyInstant().atZone(ZoneOffset.UTC).toLocalTime()
                    .equals(seriesUtcTime);
            if (!latestStartTime.equals(startTime) && !onlyDaylightSavingShift) {
                return Result.held(HoldReason.START_TIME_MISMATCH, "latest session " + latest.key() + " starts at "
                        + latestStartTime + ", series eventData.startDate starts at " + startTime
                        + " (Sydney time)");
            }
            // A drifted start time on the other side of midnight would move every date to another weekday.
            if (Math.abs(Duration.between(startTime, latestStartTime).toMinutes()) > DAYLIGHT_SAVING_SHIFT.toMinutes()) {
                return Result.held(HoldReason.DRIFT_ACROSS_MIDNIGHT, "latest session " + latest.key() + " starts at "
                        + latestStartTime + ", series eventData.startDate starts at " + startTime
                        + " (Sydney time)");
            }
            startTime = latestStartTime;
        }

        Set<String> allRecurrenceKeys = new HashSet<>();
        List<Timestamp> uncreatedRecurrences = new ArrayList<>();
        Set<String> pastRecurrenceKeys = pastRecurrenceMap.keySet();
        List<Timestamp> allRecurrences = recurrenceData.getAllRecurrences() == null
                ? List.of() : recurrenceData.getAllRecurrences();
        for (Timestamp recurrence : allRecurrences) {
            if (recurrence == null) {
                return Result.held(HoldReason.INVALID_DATA, "allRecurrences has an empty entry");
            }
            Instant recurrenceInstant = recurrence.toSqlTimestamp().toInstant().truncatedTo(ChronoUnit.SECONDS);
            // The old rule steps eventData.startDate in UTC, so every entry has its UTC time of day.
            if (!recurrenceInstant.atZone(ZoneOffset.UTC).toLocalTime().equals(seriesUtcTime)) {
                return Result.held(HoldReason.INVALID_DATA, "allRecurrences entry " + recurrenceInstant
                        + " is not at the UTC time of eventData.startDate " + seriesStart);
            }
            String key = TimeUtils.getTimestampStringFromTimezone(recurrence, SYDNEY);
            if (allRecurrenceKeys.add(key) && !pastRecurrenceKeys.contains(key)) {
                uncreatedRecurrences.add(recurrence);
            }
        }

        // Each session takes the date its key was made from, not its current start, so a session
        // that the organiser moved never frees the date it was created for.
        Map<String, PastRecurrence> sessionsByDate = new HashMap<>();
        for (PastRecurrence pastRecurrence : pastRecurrences) {
            LocalDate sessionDate = sessionDate(pastRecurrence.keyInstant(), seriesOffset, seriesUtcTime,
                    seriesStartTime);
            if (sessionDate == null) {
                return Result.held(HoldReason.START_TIME_MISMATCH, "session " + pastRecurrence.key()
                        + " is at another start time near midnight, so its date is unclear");
            }
            String date = sessionDate.toString();
            PastRecurrence previous = sessionsByDate.get(date);
            if (previous != null && previous.location() == SessionLocation.LIVE
                    && pastRecurrence.location() == SessionLocation.LIVE) {
                return Result.held(HoldReason.TWO_SESSIONS_ON_ONE_DATE,
                        date + ": " + previous.eventId() + " and " + pastRecurrence.eventId());
            }
            if (previous == null || pastRecurrence.location() == SessionLocation.LIVE
                    || previous.location() == SessionLocation.DELETED) {
                sessionsByDate.put(date, pastRecurrence);
            }
        }
        Map<String, RecurrenceDate> dates = new HashMap<>();
        sessionsByDate.forEach((date, pastRecurrence) -> dates.put(date, RecurrenceDate.builder()
                .status(pastRecurrence.location() == SessionLocation.DELETED
                        ? RecurrenceDateStatus.CANCELLED : RecurrenceDateStatus.CREATED)
                .eventId(pastRecurrence.eventId())
                .build()));

        for (Timestamp recurrence : uncreatedRecurrences) {
            String date = intendedDate(recurrence.toSqlTimestamp().toInstant(), seriesOffset).toString();
            if (dates.containsKey(date)) {
                continue;
            }
            LocalDate oldCreateDate = sydneyDateTime(recurrence).toLocalDate()
                    .minusDays(recurrenceData.getCreateDaysBefore());
            boolean missedByOldCron = Boolean.TRUE.equals(recurrenceData.getRecurrenceEnabled())
                    && oldCreateDate.isBefore(today);
            dates.put(date, RecurrenceDate.builder()
                    .status(missedByOldCron ? RecurrenceDateStatus.CANCELLED : RecurrenceDateStatus.SCHEDULED)
                    .build());
        }

        TreeSet<String> sortedDates = new TreeSet<>(dates.keySet());
        return Result.converted(RecurrenceSchedule.builder()
                .dates(dates)
                .startTime(startTime.toString())
                .timeZone(SYDNEY.getId())
                .createDaysBefore(recurrenceData.getCreateDaysBefore())
                .reservedSlots(recurrenceData.getReservedSlots() == null
                        ? new ArrayList<>() : new ArrayList<>(recurrenceData.getReservedSlots()))
                .version(FIRST_VERSION)
                .lastPattern(RecurrencePattern.builder()
                        .frequency(recurrenceData.getFrequency())
                        .startDate(sortedDates.isEmpty() ? null : sortedDates.first())
                        .endDate(sortedDates.isEmpty() ? null : sortedDates.last())
                        .build())
                .build());
    }

    static boolean isInDaylightSavingState(String location) {
        if (location == null) {
            return false;
        }
        Matcher matcher = AUSTRALIAN_STATE.matcher(location);
        return matcher.find() && DAYLIGHT_SAVING_STATES.contains(matcher.group(1))
                && !LORD_HOWE_ISLAND.matcher(location).find();
    }

    /**
     * The date the organiser meant for an instant: its date at the Sydney offset of the series base
     * event. The old rule steps instants in UTC, so after a daylight saving change the Sydney time is
     * one hour off, and near midnight also the date.
     */
    static LocalDate intendedDate(Instant recurrence, ZoneOffset seriesOffset) {
        return recurrence.atOffset(seriesOffset).toLocalDate();
    }

    /**
     * The date a session key was made for, or null when it is unclear. A key at the UTC time of the base
     * event came from the current base event. A key at its Sydney time came from a base event on the other
     * side of a daylight saving change. Any other key is at an edited start time, and its date is clear
     * only when its own Sydney date and its date at the base offset agree.
     */
    @Nullable
    private static LocalDate sessionDate(Instant key, ZoneOffset seriesOffset, LocalTime seriesUtcTime,
            LocalTime seriesStartTime) {
        LocalDate dateAtSeriesOffset = intendedDate(key, seriesOffset);
        if (key.atZone(ZoneOffset.UTC).toLocalTime().equals(seriesUtcTime)) {
            return dateAtSeriesOffset;
        }
        ZonedDateTime sydneyTime = key.atZone(SYDNEY);
        if (sydneyTime.toLocalTime().equals(seriesStartTime)
                || sydneyTime.toLocalDate().equals(dateAtSeriesOffset)) {
            return sydneyTime.toLocalDate();
        }
        return null;
    }

    private static LocalDateTime sydneyDateTime(Timestamp timestamp) {
        return timestamp.toSqlTimestamp().toInstant().atZone(SYDNEY).toLocalDateTime();
    }

    private record PastRecurrence(String key, Instant keyInstant, String eventId, SessionLocation location) {
    }
}
