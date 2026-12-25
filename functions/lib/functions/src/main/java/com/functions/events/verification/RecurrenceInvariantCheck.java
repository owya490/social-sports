package com.functions.events.verification;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.functions.events.models.NewEventData;
import com.functions.events.models.RecurrenceData;
import com.functions.events.models.RecurrenceDate;
import com.functions.events.models.RecurrenceDateStatus;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.RecurrenceTemplate;
import com.functions.events.services.OldFieldProjection;
import com.functions.events.services.RecurrenceCustomLinkResolver;
import com.functions.events.services.RecurrenceCustomLinkResolver.Session;
import com.functions.events.services.RecurrenceScheduleConversion;
import com.functions.events.services.RecurrenceScheduleConversion.HoldReason;
import com.functions.events.services.RecurrenceScheduleConversion.SessionLocation;
import com.functions.events.services.RecurringEventsCronRules;
import com.functions.events.utils.RecurrenceScheduleTimes;
import com.functions.events.verification.RecurrenceSnapshot.CreationRecord;
import com.functions.events.verification.RecurrenceSnapshot.CustomLink;
import com.functions.events.verification.RecurrenceSnapshot.LiveEvent;
import com.functions.events.verification.RecurrenceSnapshot.SeriesCopy;
import com.functions.events.verification.RecurrenceSnapshot.StoragePath;
import com.google.cloud.Timestamp;

/**
 * Checks a {@link RecurrenceSnapshot} against the rules of the recurring events rework and reports,
 * per series, every rule it breaks. It reads no clock and does no I/O, so the emulator, the dry run
 * and prod all run the same check.
 */
public final class RecurrenceInvariantCheck {
    static final ZoneId SYDNEY = ZoneId.of("Australia/Sydney");
    private static final Set<String> REGION_TIME_ZONES = ZoneId.getAvailableZoneIds();
    private static final Pattern START_TIME_FORMAT = Pattern.compile("^\\d{2}:\\d{2}$");
    private static final DateTimeFormatter PAST_RECURRENCE_KEY_FORMAT =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss O", Locale.ROOT)
                    .withResolverStyle(ResolverStyle.STRICT);

    private RecurrenceInvariantCheck() {
    }

    public enum Rule {
        /** The date map can be read: date keys, start time, time zone, create days and base event times. */
        SCHEDULE_VALID,
        /** Each date has at most one live session. */
        ONE_LIVE_SESSION_PER_DATE,
        /**
         * Every created date points to a live event with metadata, a deleted session's date is cancelled,
         * and every session that the series created is in its map.
         */
        CREATED_DATE_HAS_SESSION,
        /** After a cron run, no date is due and still not created. */
        NO_DUE_DATE_LEFT,
        /** A session starts, at creation, at its date and the series start time in the series time zone. */
        SESSION_STARTS_AT_DATE_AND_TIME,
        /** {@code allRecurrences} and {@code pastRecurrences} match the date map. */
        OLD_FIELDS_MATCH,
        /** Every custom link of the series opens the session that the link rule picks. */
        CUSTOM_LINK_TARGET,
        /** The series is in exactly one of the four paths, or it is on the hold list. */
        ONE_PATH_OR_HELD
    }

    public enum SeriesState {
        CONVERTED,
        /** Not converted, and the conversion holds it: it is on the hold list. */
        HELD,
        /** Not converted, and the conversion would convert it. */
        NOT_CONVERTED,
        /** No copy of the series exists, but a custom link or creation record names it. */
        MISSING
    }

    /** @param reportDetail fixed text for reports that cannot include values from stored data */
    public record Violation(Rule rule, @Nullable String date, String detail,
            @JsonIgnore @Nullable String reportDetail) {
        public Violation(Rule rule, @Nullable String date, String detail) {
            this(rule, date, detail, null);
        }
    }

    public record SeriesResult(String seriesId, List<StoragePath> paths, SeriesState state,
            @Nullable HoldReason holdReason, @Nullable String holdDetail, List<Violation> violations) {
    }

    public record Report(Map<String, SeriesResult> series) {
        public boolean isClean() {
            return series.values().stream().allMatch(result -> result.violations().isEmpty());
        }

        public Map<Rule, Integer> violationCounts() {
            Map<Rule, Integer> counts = new EnumMap<>(Rule.class);
            for (SeriesResult result : series.values()) {
                for (Violation violation : result.violations()) {
                    counts.merge(violation.rule(), 1, Integer::sum);
                }
            }
            return counts;
        }

        public List<SeriesResult> holdList() {
            return series.values().stream().filter(result -> result.state() == SeriesState.HELD).toList();
        }
    }

    /**
     * @param now             when the check runs; {@code today} is its Sydney date
     * @param cutoverDate     the first Sydney date when the old cron does not run
     * @param lastCronRun     the instant used to determine which dates were due; custom links may still
     *                        point where the link rule pointed at any moment since then
     * @param afterCronRun    whether a cron run on {@code today} has finished. Only then must no date be
     *                        due, and must every series be converted or held.
     * @param creationRecords sessions created by the new code, as the cron wrote them
     */
    public record Context(Instant now, LocalDate cutoverDate, Instant lastCronRun, boolean afterCronRun,
            List<CreationRecord> creationRecords) {
        public Context {
            creationRecords = List.copyOf(creationRecords);
        }

        /** A check right after the cron run that started at 00:00 Sydney time on the date of {@code now}. */
        public static Context afterCronRun(Instant now, LocalDate cutoverDate, List<CreationRecord> creationRecords) {
            return new Context(now, cutoverDate, startOfSydneyDay(now), true, creationRecords);
        }

        /** A check at any other time, for example before the release. */
        public static Context anyTime(Instant now, LocalDate cutoverDate) {
            return new Context(now, cutoverDate, startOfSydneyDay(now), false, List.of());
        }

        LocalDate today() {
            return now.atZone(SYDNEY).toLocalDate();
        }

        private static Instant startOfSydneyDay(Instant instant) {
            return instant.atZone(SYDNEY).toLocalDate().atStartOfDay(SYDNEY).toInstant();
        }
    }

    public static Report check(RecurrenceSnapshot snapshot, Context context) {
        Map<String, Set<String>> ownersByEventId = new HashMap<>();
        snapshot.series().forEach((seriesId, copies) -> {
            for (SeriesCopy copy : copies) {
                if (copy.schedule() == null || copy.schedule().getDates() == null) {
                    continue;
                }
                for (RecurrenceDate date : copy.schedule().getDates().values()) {
                    if (date != null && date.getEventId() != null) {
                        ownersByEventId.computeIfAbsent(date.getEventId(), ignored -> new TreeSet<>()).add(seriesId);
                    }
                }
            }
        });

        Map<String, List<LiveEvent>> backlinkedSessions = new HashMap<>();
        for (LiveEvent event : snapshot.liveEvents().values()) {
            if (event.recurrenceTemplateId() != null) {
                backlinkedSessions.computeIfAbsent(event.recurrenceTemplateId(), ignored -> new ArrayList<>())
                        .add(event);
            }
        }
        Map<String, List<CustomLink>> linksBySeries = new HashMap<>();
        for (CustomLink link : snapshot.customLinks()) {
            if (link.referenceId() != null && !link.referenceId().isEmpty()) {
                linksBySeries.computeIfAbsent(link.referenceId(), ignored -> new ArrayList<>()).add(link);
            }
        }
        Map<String, List<CreationRecord>> creationRecords = new HashMap<>();
        for (CreationRecord record : context.creationRecords()) {
            creationRecords.computeIfAbsent(record.seriesId(), ignored -> new ArrayList<>()).add(record);
        }

        Map<String, SeriesResult> results = new TreeMap<>();
        for (Map.Entry<String, List<SeriesCopy>> entry : snapshot.series().entrySet()) {
            String seriesId = entry.getKey();
            SeriesInput input = new SeriesInput(seriesId, entry.getValue(),
                    backlinkedSessions.getOrDefault(seriesId, List.of()),
                    linksBySeries.getOrDefault(seriesId, List.of()),
                    creationRecords.getOrDefault(seriesId, List.of()));
            results.put(seriesId, checkSeries(snapshot, context, input, ownersByEventId));
        }
        for (String seriesId : union(linksBySeries.keySet(), creationRecords.keySet())) {
            if (results.containsKey(seriesId)) {
                continue;
            }
            List<Violation> violations = new ArrayList<>();
            for (CustomLink link : linksBySeries.getOrDefault(seriesId, List.of())) {
                violations.add(new Violation(Rule.CUSTOM_LINK_TARGET, null,
                        "link " + link.linkId() + " names a series that does not exist",
                        "Link names a missing series"));
            }
            checkCreationRecords(snapshot, creationRecords.getOrDefault(seriesId, List.of()), null, violations);
            if (!violations.isEmpty()) {
                results.put(seriesId, new SeriesResult(seriesId, List.of(), SeriesState.MISSING, null, null,
                        List.copyOf(violations)));
            }
        }
        return new Report(results);
    }

    /**
     * Converts legacy series in memory and projects the old fields as of the cron run.
     * The check reports any holds on the returned snapshot.
     */
    public static RecurrenceSnapshot convertedAsTheCronWould(RecurrenceSnapshot snapshot, Instant cronRun,
            LocalDate cutoverDate) {
        Map<String, List<SeriesCopy>> series = new HashMap<>(snapshot.series());
        for (Map.Entry<String, List<SeriesCopy>> entry : snapshot.series().entrySet()) {
            List<SeriesCopy> copies = entry.getValue();
            if (copies.stream().anyMatch(copy -> copy.schedule() != null)) {
                continue;
            }
            List<RecurrenceTemplate> templates = copies.stream().map(SeriesCopy::template).toList();
            RecurrenceScheduleConversion.Result result;
            try {
                result = previewConversion(snapshot, templates, cutoverDate);
            } catch (RuntimeException e) {
                // The check runs the conversion again and reports the failure.
                continue;
            }
            if (!result.isHeld()) {
                SeriesCopy copy = copies.get(0);
                series.put(entry.getKey(), List.of(new SeriesCopy(copy.path(),
                        withProjectedOldFields(copy.template(), result.schedule(), cronRun), result.schedule())));
            }
        }
        return new RecurrenceSnapshot(series, snapshot.liveEvents(), snapshot.deletedEventIds(),
                snapshot.eventsMetadataIds(), snapshot.customLinks());
    }

    private static RecurrenceScheduleConversion.Result previewConversion(RecurrenceSnapshot snapshot,
            List<RecurrenceTemplate> templates, LocalDate cutoverDate) {
        // The cron checks the base event before conversion, but a duplicate series takes priority.
        if (templates.size() == 1) {
            NewEventData event = templates.get(0).getEventData();
            if (event == null || event.getStartDate() == null || event.getEndDate() == null
                    || event.getRegistrationDeadline() == null || templates.get(0).getRecurrenceData() == null) {
                return new RecurrenceScheduleConversion.Result(null, HoldReason.INVALID_DATA,
                        "eventData, its startDate, endDate or registrationDeadline, or recurrenceData is missing");
            }
        }
        return RecurrenceScheduleConversion.convert(templates, sessionLocations(snapshot, templates), cutoverDate);
    }

    private static RecurrenceTemplate withProjectedOldFields(RecurrenceTemplate template, RecurrenceSchedule schedule,
            Instant cronRun) {
        NewEventData eventData = template.getEventData();
        Duration duration = RecurrenceScheduleTimes.sessionDuration(eventData.getStartDate(), eventData.getEndDate());
        OldFieldProjection.OldFields oldFields = OldFieldProjection.project(schedule, duration, cronRun);
        return template.toBuilder()
                .recurrenceData(template.getRecurrenceData().toBuilder()
                        .allRecurrences(oldFields.allRecurrences())
                        .pastRecurrences(oldFields.pastRecurrences())
                        .build())
                .build();
    }

    private record SeriesInput(String seriesId, List<SeriesCopy> copies, List<LiveEvent> backlinkedSessions,
            List<CustomLink> links, List<CreationRecord> creationRecords) {
    }

    private static SeriesResult checkSeries(RecurrenceSnapshot snapshot, Context context, SeriesInput input,
            Map<String, Set<String>> ownersByEventId) {
        List<StoragePath> paths = input.copies().stream().map(SeriesCopy::path).sorted().toList();
        List<Violation> violations = new ArrayList<>();
        SeriesCopy converted = input.copies().stream().filter(copy -> copy.schedule() != null).findFirst()
                .orElse(null);
        if (converted == null) {
            return checkUnconverted(snapshot, context, input, paths);
        }
        if (input.copies().size() > 1) {
            violations.add(new Violation(Rule.ONE_PATH_OR_HELD, null,
                    "converted series has " + input.copies().size() + " copies: " + paths,
                    "Converted series has more than one copy"));
        }

        checkEventOwnership(snapshot, input, ownersByEventId, violations);
        RecurrenceSchedule schedule = converted.schedule();
        RecurrenceTemplate template = converted.template();
        NewEventData eventData = template.getEventData();
        List<Violation> invalid = validate(schedule, template);
        violations.addAll(invalid);
        checkOldFieldInputs(schedule, template.getRecurrenceData(), violations);
        if (eventData != null) {
            checkCustomLinkOwners(input.links(), eventData.getOrganiserId(), violations);
        }
        if (!invalid.isEmpty()) {
            return new SeriesResult(input.seriesId(), paths, SeriesState.CONVERTED, null, null, violations);
        }
        Duration duration = RecurrenceScheduleTimes.sessionDuration(eventData.getStartDate(), eventData.getEndDate());

        checkOneLiveSessionPerDate(snapshot, input, schedule, template, violations);
        checkCreatedDatesHaveSessions(snapshot, input, schedule, context.afterCronRun(), violations);
        if (context.afterCronRun()) {
            boolean recurrenceEnabled = Boolean.TRUE.equals(template.getRecurrenceData().getRecurrenceEnabled());
            Instant cronRun = context.lastCronRun();
            LocalDate cronDay = cronRun.atZone(SYDNEY).toLocalDate();
            for (LocalDate date : RecurringEventsCronRules.dueDates(schedule, recurrenceEnabled, duration,
                    cronDay, cronRun)) {
                violations.add(new Violation(Rule.NO_DUE_DATE_LEFT, date.toString(),
                        "date is due after the cron run but is not created"));
            }
        }
        checkCreationRecords(snapshot, input.creationRecords(), schedule, violations);
        checkOldFields(schedule, template, duration, context, violations);
        checkCustomLinks(snapshot, context, input, schedule, violations);
        return new SeriesResult(input.seriesId(), paths, SeriesState.CONVERTED, null, null, violations);
    }

    private static SeriesResult checkUnconverted(RecurrenceSnapshot snapshot, Context context, SeriesInput input,
            List<StoragePath> paths) {
        List<RecurrenceTemplate> templates = input.copies().stream().map(SeriesCopy::template).toList();
        RecurrenceScheduleConversion.Result result;
        try {
            result = previewConversion(snapshot, templates, context.cutoverDate());
        } catch (RuntimeException e) {
            return new SeriesResult(input.seriesId(), paths, SeriesState.NOT_CONVERTED, null, null,
                    List.of(new Violation(Rule.SCHEDULE_VALID, null,
                            "conversion failed: " + e, "Series conversion failed")));
        }
        if (result.isHeld()) {
            return new SeriesResult(input.seriesId(), paths, SeriesState.HELD, result.holdReason(),
                    result.holdDetail(), List.of());
        }
        List<Violation> violations = context.afterCronRun()
                ? List.of(new Violation(Rule.ONE_PATH_OR_HELD, null,
                        "series is neither converted nor held after a cron run",
                        "Cron left the series unconverted and did not hold it"))
                : List.of();
        return new SeriesResult(input.seriesId(), paths, SeriesState.NOT_CONVERTED, null, null, violations);
    }

    /**
     * Where each session named in {@code pastRecurrences} is, in the form the conversion reads. A
     * session in both places counts as live, because it still takes bookings.
     */
    public static Map<String, SessionLocation> sessionLocations(RecurrenceSnapshot snapshot,
            Collection<RecurrenceTemplate> templates) {
        Map<String, SessionLocation> locations = new HashMap<>();
        for (RecurrenceTemplate template : templates) {
            RecurrenceData recurrenceData = template.getRecurrenceData();
            if (recurrenceData == null || recurrenceData.getPastRecurrences() == null) {
                continue;
            }
            for (String eventId : recurrenceData.getPastRecurrences().values()) {
                if (eventId == null) {
                    continue;
                }
                if (snapshot.liveEvents().containsKey(eventId)) {
                    locations.put(eventId, SessionLocation.LIVE);
                } else if (snapshot.deletedEventIds().contains(eventId)) {
                    locations.put(eventId, SessionLocation.DELETED);
                }
            }
        }
        return locations;
    }

    private static List<Violation> validate(RecurrenceSchedule schedule, RecurrenceTemplate template) {
        List<Violation> problems = new ArrayList<>();
        String timeZone = schedule.getTimeZone();
        boolean validTimeZone = timeZone != null && REGION_TIME_ZONES.contains(timeZone);
        if (!validTimeZone) {
            problems.add(new Violation(Rule.SCHEDULE_VALID, null,
                    "timeZone is not an IANA zone: " + timeZone, "Schedule time zone is invalid"));
        }
        String startTime = String.valueOf(schedule.getStartTime());
        boolean validStartTime = START_TIME_FORMAT.matcher(startTime).matches();
        try {
            LocalTime.parse(startTime);
        } catch (DateTimeException e) {
            validStartTime = false;
        }
        if (!validStartTime) {
            problems.add(new Violation(Rule.SCHEDULE_VALID, null,
                    "startTime is not HH:mm: " + startTime, "Schedule start time is invalid"));
        }
        if (schedule.getCreateDaysBefore() == null || schedule.getCreateDaysBefore() < 0) {
            problems.add(new Violation(Rule.SCHEDULE_VALID, null,
                    "createDaysBefore is missing or negative: " + schedule.getCreateDaysBefore(),
                    "Schedule createDaysBefore is missing or negative"));
        }
        if (schedule.getVersion() == null) {
            problems.add(new Violation(Rule.SCHEDULE_VALID, null,
                    "version is missing", "Schedule version is missing"));
        }
        if (schedule.getDates() == null) {
            problems.add(new Violation(Rule.SCHEDULE_VALID, null, "dates is missing", "Date map is missing"));
        } else {
            for (Map.Entry<String, RecurrenceDate> entry : new TreeMap<>(schedule.getDates()).entrySet()) {
                String key = entry.getKey();
                if (!isDateKey(key)) {
                    problems.add(new Violation(Rule.SCHEDULE_VALID, null,
                            "date key is not YYYY-MM-DD: " + key, "Date key is invalid"));
                } else if (validTimeZone && validStartTime) {
                    try {
                        Instant start = RecurrenceScheduleTimes.startInstant(schedule, LocalDate.parse(key));
                        RecurrenceScheduleTimes.toTimestamp(start);
                    } catch (DateTimeException | IllegalArgumentException e) {
                        problems.add(new Violation(Rule.SCHEDULE_VALID, null,
                                "date " + key + " starts outside the Firestore Timestamp range",
                                "Session start is outside the Firestore timestamp range"));
                    }
                }
                if (entry.getValue() == null || entry.getValue().getStatus() == null) {
                    problems.add(new Violation(Rule.SCHEDULE_VALID, null,
                            "date " + key + " has no status", "Date status is missing"));
                }
            }
        }
        NewEventData eventData = template.getEventData();
        if (eventData == null || eventData.getStartDate() == null || eventData.getRegistrationDeadline() == null) {
            problems.add(new Violation(Rule.SCHEDULE_VALID, null,
                    "eventData.startDate or eventData.registrationDeadline is missing",
                    "Base event start or registration deadline is missing"));
        }
        if (eventData != null && eventData.getEndDate() == null) {
            problems.add(new Violation(Rule.SCHEDULE_VALID, null,
                    "eventData.endDate is missing", "Base event end is missing"));
        }
        // RecurrenceSeriesRepository rejects a write that breaks this order, so the cron could never convert the series.
        if (eventData != null && eventData.getStartDate() != null && eventData.getEndDate() != null
                && eventData.getRegistrationDeadline() != null
                && (eventData.getEndDate().compareTo(eventData.getStartDate()) < 0
                        || eventData.getRegistrationDeadline().compareTo(eventData.getEndDate()) > 0)) {
            problems.add(new Violation(Rule.SCHEDULE_VALID, null,
                    "eventData needs startDate <= endDate and registrationDeadline <= endDate",
                    "Base event ends before it starts, or registration closes after it ends"));
        }
        if (template.getRecurrenceData() == null) {
            problems.add(new Violation(Rule.SCHEDULE_VALID, null,
                    "recurrenceData is missing", "Series recurrence data is missing"));
        }
        return problems;
    }

    private static boolean isDateKey(String key) {
        try {
            return LocalDate.parse(key).toString().equals(key);
        } catch (DateTimeException e) {
            return false;
        }
    }

    private static void checkOneLiveSessionPerDate(RecurrenceSnapshot snapshot, SeriesInput input,
            RecurrenceSchedule schedule, RecurrenceTemplate template, List<Violation> violations) {
        Map<String, Set<String>> liveSessionsByDate = new TreeMap<>();
        schedule.getDates().forEach((date, recurrenceDate) -> {
            if (recurrenceDate.getEventId() != null && snapshot.liveEvents().containsKey(recurrenceDate.getEventId())) {
                liveSessionsByDate.computeIfAbsent(date, ignored -> new TreeSet<>()).add(recurrenceDate.getEventId());
            }
        });
        for (LiveEvent session : input.backlinkedSessions()) {
            if (session.recurrenceDate() != null) {
                liveSessionsByDate.computeIfAbsent(session.recurrenceDate(), ignored -> new TreeSet<>())
                        .add(session.eventId());
            }
        }
        // A rollback lets the old cron add sessions to pastRecurrences only, so those count too.
        Map<String, String> pastRecurrences = template.getRecurrenceData().getPastRecurrences();
        if (pastRecurrences != null) {
            ZoneId zone = ZoneId.of(schedule.getTimeZone());
            pastRecurrences.forEach((key, eventId) -> {
                Instant keyInstant = parsePastRecurrenceKey(key);
                if (keyInstant != null && eventId != null && snapshot.liveEvents().containsKey(eventId)) {
                    String date = keyInstant.atZone(zone).toLocalDate().toString();
                    liveSessionsByDate.computeIfAbsent(date, ignored -> new TreeSet<>()).add(eventId);
                }
            });
        }
        liveSessionsByDate.forEach((date, eventIds) -> {
            if (eventIds.size() > 1) {
                violations.add(new Violation(Rule.ONE_LIVE_SESSION_PER_DATE, date,
                        eventIds.size() + " live sessions: " + String.join(", ", eventIds)));
            }
        });
    }

    private static void checkCreatedDatesHaveSessions(RecurrenceSnapshot snapshot, SeriesInput input,
            RecurrenceSchedule schedule, boolean afterCronRun, List<Violation> violations) {
        Map<String, String> dateByEventId = new HashMap<>();
        for (Map.Entry<String, RecurrenceDate> entry : new TreeMap<>(schedule.getDates()).entrySet()) {
            String date = entry.getKey();
            RecurrenceDate recurrenceDate = entry.getValue();
            String eventId = recurrenceDate.getEventId();
            if (eventId != null) {
                String otherDate = dateByEventId.putIfAbsent(eventId, date);
                if (otherDate != null) {
                    violations.add(new Violation(Rule.CREATED_DATE_HAS_SESSION, date,
                            "event " + eventId + " is also on " + otherDate, "Two dates point to the same session"));
                }
            }
            boolean live = eventId != null && snapshot.liveEvents().containsKey(eventId);
            boolean deleted = eventId != null && snapshot.deletedEventIds().contains(eventId);
            switch (recurrenceDate.getStatus()) {
                case CREATED -> {
                    if (eventId == null) {
                        violations.add(new Violation(Rule.CREATED_DATE_HAS_SESSION, date,
                                "created date has no event ID", "Created date has no session ID"));
                    } else if (live) {
                        if (!snapshot.eventsMetadataIds().contains(eventId)) {
                            violations.add(new Violation(Rule.CREATED_DATE_HAS_SESSION, date,
                                    "event " + eventId + " has no EventsMetadata", "Session metadata is missing"));
                        }
                    } else if (deleted) {
                        // An old browser tab can still delete a session without touching the map; the
                        // next cron run marks the date cancelled.
                        if (afterCronRun) {
                            violations.add(new Violation(Rule.CREATED_DATE_HAS_SESSION, date,
                                    "event " + eventId + " is in DeletedEvents, so the date must be cancelled",
                                    "Created date points to a deleted session"));
                        }
                    } else {
                        violations.add(new Violation(Rule.CREATED_DATE_HAS_SESSION, date,
                                "event " + eventId + " is in neither Events nor DeletedEvents", "Session is missing"));
                    }
                }
                case CANCELLED -> {
                    if (live) {
                        violations.add(new Violation(Rule.CREATED_DATE_HAS_SESSION, date,
                                "cancelled date still has live event " + eventId,
                                "Cancelled date points to a live session"));
                    }
                }
                case SCHEDULED -> {
                    if (eventId != null) {
                        violations.add(new Violation(Rule.CREATED_DATE_HAS_SESSION, date,
                                "scheduled date has event " + eventId, "Scheduled date has a session ID"));
                    }
                }
            }
        }
        for (LiveEvent session : input.backlinkedSessions()) {
            RecurrenceDate recurrenceDate = session.recurrenceDate() == null
                    ? null : schedule.getDates().get(session.recurrenceDate());
            if (recurrenceDate == null || !session.eventId().equals(recurrenceDate.getEventId())) {
                violations.add(new Violation(Rule.CREATED_DATE_HAS_SESSION, session.recurrenceDate(),
                        "session " + session.eventId() + " of this series is not in its map",
                        "Date map is missing the session"));
            }
        }
    }

    private static void checkEventOwnership(RecurrenceSnapshot snapshot, SeriesInput input,
            Map<String, Set<String>> ownersByEventId, List<Violation> violations) {
        Set<Violation> ownershipViolations = new LinkedHashSet<>();
        for (SeriesCopy copy : input.copies()) {
            if (copy.schedule() == null || copy.schedule().getDates() == null) {
                continue;
            }
            new TreeMap<>(copy.schedule().getDates()).forEach((date, recurrenceDate) -> {
                if (recurrenceDate == null || recurrenceDate.getEventId() == null) {
                    return;
                }
                String eventId = recurrenceDate.getEventId();
                Set<String> owners = ownersByEventId.get(eventId);
                if (owners.size() > 1) {
                    ownershipViolations.add(new Violation(Rule.CREATED_DATE_HAS_SESSION, date,
                            "event " + eventId + " is named by multiple series: " + owners,
                            "More than one series claims the session"));
                }
                LiveEvent event = snapshot.liveEvents().get(eventId);
                if (event != null && event.recurrenceTemplateId() != null
                        && !input.seriesId().equals(event.recurrenceTemplateId())) {
                    ownershipViolations.add(new Violation(Rule.CREATED_DATE_HAS_SESSION, date,
                            "event " + eventId + " links back to series " + event.recurrenceTemplateId(),
                            "Session points to a different series"));
                }
            });
        }
        violations.addAll(ownershipViolations);
    }

    private static void checkCreationRecords(RecurrenceSnapshot snapshot, List<CreationRecord> records,
            @Nullable RecurrenceSchedule schedule, List<Violation> violations) {
        for (CreationRecord record : records) {
            Instant expected;
            try {
                expected = ZonedDateTime.of(LocalDate.parse(record.date()), LocalTime.parse(record.startTime()),
                        ZoneId.of(record.timeZone())).toInstant();
            } catch (DateTimeException e) {
                violations.add(new Violation(Rule.SESSION_STARTS_AT_DATE_AND_TIME, record.date(),
                        "creation record of event " + record.eventId() + " cannot be read",
                        "Creation record is invalid"));
                continue;
            }
            if (!expected.equals(record.startDate())) {
                violations.add(new Violation(Rule.SESSION_STARTS_AT_DATE_AND_TIME, record.date(),
                        "event " + record.eventId() + " was created at " + record.startDate() + ", expected "
                                + expected + " (" + record.startTime() + " " + record.timeZone() + ")"));
            }
            if (schedule == null) {
                continue;
            }
            RecurrenceDate recurrenceDate = schedule.getDates().get(record.date());
            if (recurrenceDate == null || !record.eventId().equals(recurrenceDate.getEventId())) {
                violations.add(new Violation(Rule.SESSION_STARTS_AT_DATE_AND_TIME, record.date(),
                        "event " + record.eventId() + " was created for this date, but the map does not point to it",
                        "Date map does not point to the created session"));
            }
            LiveEvent event = snapshot.liveEvents().get(record.eventId());
            if (event != null && (event.recurrenceTemplateId() == null || event.recurrenceDate() == null)) {
                violations.add(new Violation(Rule.CREATED_DATE_HAS_SESSION, record.date(),
                        "event " + record.eventId() + " is missing its recurrence backlink",
                        "Session has no recurrence backlink"));
            }
        }
    }

    private static void checkOldFieldInputs(RecurrenceSchedule schedule, @Nullable RecurrenceData recurrenceData,
            List<Violation> violations) {
        if (recurrenceData == null) {
            return;
        }
        if (recurrenceData.getRecurrenceEnabled() == null) {
            violations.add(new Violation(Rule.OLD_FIELDS_MATCH, null,
                    "recurrenceData.recurrenceEnabled is missing", "Legacy recurrenceEnabled is missing"));
        }
        Integer oldCreateDaysBefore = recurrenceData.getCreateDaysBefore();
        if (!Objects.equals(oldCreateDaysBefore, schedule.getCreateDaysBefore())) {
            violations.add(new Violation(Rule.OLD_FIELDS_MATCH, null,
                    "recurrenceData.createDaysBefore is " + oldCreateDaysBefore + ", expected "
                            + schedule.getCreateDaysBefore(), "Legacy createDaysBefore differs from the schedule"));
        }
        List<Timestamp> storedAllRecurrences = recurrenceData.getAllRecurrences();
        if (storedAllRecurrences == null) {
            violations.add(new Violation(Rule.OLD_FIELDS_MATCH, null,
                    "allRecurrences is missing", "Legacy allRecurrences is missing"));
        } else {
            for (Timestamp timestamp : storedAllRecurrences) {
                if (timestamp == null) {
                    violations.add(new Violation(Rule.OLD_FIELDS_MATCH, null,
                            "allRecurrences has a null entry", "Legacy allRecurrences has a null entry"));
                }
            }
        }
    }

    private static void checkOldFields(RecurrenceSchedule schedule, RecurrenceTemplate template,
            Duration duration, Context context, List<Violation> violations) {
        OldFieldProjection.OldFields expected;
        try {
            expected = OldFieldProjection.project(schedule, duration, context.now());
        } catch (IllegalStateException e) {
            violations.add(new Violation(Rule.OLD_FIELDS_MATCH, null,
                    "the date map cannot be projected: " + e.getMessage(),
                    "Cannot derive the legacy fields from the date map"));
            return;
        }
        RecurrenceData recurrenceData = template.getRecurrenceData();
        Map<String, String> storedPast = recurrenceData.getPastRecurrences() == null
                ? Map.of() : recurrenceData.getPastRecurrences();
        for (String key : union(storedPast.keySet(), expected.pastRecurrences().keySet())) {
            String stored = storedPast.get(key);
            String wanted = expected.pastRecurrences().get(key);
            // The old cron skips a key that is present, even with no event ID.
            if (storedPast.containsKey(key) != expected.pastRecurrences().containsKey(key) || stored == null
                    || !Objects.equals(stored, wanted)) {
                violations.add(new Violation(Rule.OLD_FIELDS_MATCH, null,
                        "pastRecurrences[" + key + "] is " + describe(storedPast, key) + ", expected "
                                + describe(expected.pastRecurrences(), key), "Legacy pastRecurrences differs from the date map"));
            }
        }

        Set<Instant> storedAll = new TreeSet<>();
        if (recurrenceData.getAllRecurrences() != null) {
            recurrenceData.getAllRecurrences().stream().filter(Objects::nonNull)
                    .map(RecurrenceInvariantCheck::toInstant).forEach(storedAll::add);
        }
        Set<Instant> expectedAll = new TreeSet<>();
        expected.allRecurrences().forEach(timestamp -> expectedAll.add(toInstant(timestamp)));
        // The old cron can still create an expired session until its create day's cron run finishes.
        Set<Instant> expiredSinceLastWrite = new HashSet<>();
        Integer oldCreateDaysBefore = recurrenceData.getCreateDaysBefore();
        if (oldCreateDaysBefore != null) {
            LocalDate today = context.today();
            for (String date : schedule.getDates().keySet()) {
                LocalDate localDate = LocalDate.parse(date);
                if (RecurrenceScheduleTimes.isExpired(schedule, localDate, duration, context.now())) {
                    Instant start = RecurrenceScheduleTimes.startInstant(schedule, localDate);
                    LocalDate oldCreateDay = start.atZone(SYDNEY).toLocalDate().minusDays(oldCreateDaysBefore);
                    if (oldCreateDay.isBefore(today) || (oldCreateDay.equals(today) && context.afterCronRun())) {
                        expiredSinceLastWrite.add(start);
                    }
                }
            }
        }
        for (Instant instant : expectedAll) {
            if (!storedAll.contains(instant)) {
                violations.add(new Violation(Rule.OLD_FIELDS_MATCH, null,
                        "allRecurrences is missing " + instant, "Legacy allRecurrences is missing a session start"));
            }
        }
        for (Instant instant : storedAll) {
            if (!expectedAll.contains(instant) && !expiredSinceLastWrite.contains(instant)) {
                violations.add(new Violation(Rule.OLD_FIELDS_MATCH, null,
                        "allRecurrences has " + instant + ", which the date map does not allow",
                        "Legacy allRecurrences has an extra session start"));
            }
        }
    }

    private static void checkCustomLinkOwners(List<CustomLink> links, String organiserId, List<Violation> violations) {
        for (CustomLink link : links) {
            if (!Objects.equals(link.organiserId(), organiserId)) {
                violations.add(new Violation(Rule.CUSTOM_LINK_TARGET, null,
                        "link " + link.linkId() + " belongs to a different organiser",
                        "Link belongs to a different organiser"));
            }
        }
    }

    private static void checkCustomLinks(RecurrenceSnapshot snapshot, Context context, SeriesInput input,
            RecurrenceSchedule schedule, List<Violation> violations) {
        List<Session> sessions = new ArrayList<>();
        Set<String> liveIds = new LinkedHashSet<>();
        boolean missingStart = false;
        for (Map.Entry<String, RecurrenceDate> entry : new TreeMap<>(schedule.getDates()).entrySet()) {
            RecurrenceDate recurrenceDate = entry.getValue();
            if (recurrenceDate.getStatus() == RecurrenceDateStatus.CREATED && recurrenceDate.getEventId() != null) {
                LiveEvent event = snapshot.liveEvents().get(recurrenceDate.getEventId());
                if (event == null) {
                    continue;
                }
                liveIds.add(event.eventId());
                if (event.startDate() == null) {
                    missingStart = true;
                    violations.add(new Violation(Rule.CUSTOM_LINK_TARGET, entry.getKey(), "session start is missing",
                            "Session start is missing"));
                } else {
                    sessions.add(new Session(entry.getKey(), event.eventId(), event.startDate()));
                }
            }
        }
        if (input.links().isEmpty()) {
            return;
        }
        Set<String> acceptable = missingStart ? liveIds
                : acceptableLinkTargets(sessions, context.lastCronRun(), context.now());
        for (CustomLink link : input.links()) {
            String target = link.eventReference() == null || link.eventReference().isEmpty()
                    ? null : link.eventReference();
            if (!acceptable.contains(target)) {
                violations.add(new Violation(Rule.CUSTOM_LINK_TARGET, null,
                        "link " + link.linkId() + " opens " + target + ", expected one of " + acceptable,
                        "Link points to the wrong session"));
            }
        }
    }

    /**
     * The targets the link rule gives at any moment from {@code from} to {@code to}. The rule changes
     * only when a session starts, so it is enough to evaluate it at {@code from} and at each
     * start after {@code from} through {@code to}.
     */
    private static Set<String> acceptableLinkTargets(List<Session> sessions, Instant from, Instant to) {
        Set<String> targets = new LinkedHashSet<>();
        targets.add(RecurrenceCustomLinkResolver.resolveTarget(sessions, from).orElse(null));
        for (Session session : sessions) {
            if (session.start().isAfter(from) && !session.start().isAfter(to)) {
                targets.add(RecurrenceCustomLinkResolver.resolveTarget(sessions, session.start()).orElse(null));
            }
        }
        return targets;
    }

    @Nullable
    private static Instant parsePastRecurrenceKey(String key) {
        try {
            return OffsetDateTime.parse(key, PAST_RECURRENCE_KEY_FORMAT).toInstant();
        } catch (DateTimeException e) {
            return null;
        }
    }

    private static String describe(Map<String, String> pastRecurrences, String key) {
        return pastRecurrences.containsKey(key) ? String.valueOf(pastRecurrences.get(key)) : "absent";
    }

    private static Instant toInstant(Timestamp timestamp) {
        return Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
    }

    private static Set<String> union(Set<String> first, Set<String> second) {
        Set<String> union = new TreeSet<>(first);
        union.addAll(second);
        return union;
    }
}
