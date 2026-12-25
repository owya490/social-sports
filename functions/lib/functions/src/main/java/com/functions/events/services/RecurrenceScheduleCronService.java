package com.functions.events.services;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import javax.annotation.Nullable;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.functions.events.handlers.CreateEventHandler;
import com.functions.events.models.NewEventData;
import com.functions.events.models.RecurrenceData;
import com.functions.events.models.RecurrenceDate;
import com.functions.events.models.RecurrenceDateStatus;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.RecurrenceSessionEventData;
import com.functions.events.models.RecurrenceTemplate;
import com.functions.events.repositories.EventsRepository;
import com.functions.events.repositories.EventsRepository.StoredEvent;
import com.functions.events.repositories.RecurrenceSeriesRepository;
import com.functions.events.repositories.RecurrenceSeriesRepository.AllSeries;
import com.functions.events.repositories.RecurrenceSeriesRepository.SeriesCopy;
import com.functions.events.repositories.RecurrenceSeriesRepository.SeriesWrite;
import com.functions.events.services.RecurrenceCustomLinkResolver.Session;
import com.functions.events.services.RecurrenceScheduleConversion.HoldReason;
import com.functions.events.services.RecurrenceScheduleConversion.SessionLocation;
import com.functions.events.services.ReservedSlotService.NewEventBooking;
import com.functions.events.utils.EventIdGenerator;
import com.functions.events.utils.RecurrenceScheduleTimes;
import com.functions.firebase.services.FirebaseService;
import com.functions.global.handlers.Global;
import com.functions.utils.JavaUtils;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Transaction;

/**
 * Creates the sessions of series that store a date map. Each session is created in its own short
 * transaction that reads the series again and checks that the date is still due, so a retry, a second
 * run or a concurrent save never creates a date twice.
 */
public class RecurrenceScheduleCronService {
    private static final Logger logger = LoggerFactory.getLogger(RecurrenceScheduleCronService.class);
    static final ZoneId CRON_ZONE = ZoneId.of("Australia/Sydney");
    // Add the production cutover date at release.
    private static final Map<String, LocalDate> CUTOVER_DATES = Map.of(
            "socialsports-44162", LocalDate.of(2026, 12, 21));
    // A series never has this many dates; the bound only stops a loop that a defect could cause.
    private static final int MAX_ATTEMPTS_PER_SERIES = 1000;

    private final Clock clock;
    @Nullable
    private final LocalDate cutoverDate;

    /**
     * @param cutoverDate the first Sydney date on which the old cron no longer runs. Conversion needs it;
     *                    a caller that only runs converted series may pass null.
     */
    public RecurrenceScheduleCronService(Clock clock, @Nullable LocalDate cutoverDate) {
        this.clock = clock;
        this.cutoverDate = cutoverDate;
    }

    @Nullable
    public static LocalDate configuredCutoverDate() {
        String project = Global.getEnv("PROJECT_NAME");
        return project == null ? null : CUTOVER_DATES.get(project);
    }

    public record RunResult(List<String> createdEventIds, List<String> heldSeriesIds, List<String> failedSeriesIds,
            List<String> movedToInactiveSeriesIds) {
    }

    public record SeriesResult(String seriesId, List<String> createdEventIds, HoldReason holdReason,
            boolean movedToInactive) {
    }

    /**
     * Runs every listed series. InActive series still need updates when sessions end
     * or a session moves or is deleted.
     */
    public RunResult runAll() throws Exception {
        Instant now = clock.instant();
        LocalDate today = LocalDate.ofInstant(now, CRON_ZONE);
        AllSeries allSeries = RecurrenceSeriesRepository.readAllSeries();
        Set<String> seriesIds = new TreeSet<>(allSeries.copies().keySet());
        allSeries.unreadable().forEach((path, error) -> {
            logger.error("Recurrence schedule cron could not read {}: {}", path, error);
            seriesIds.add(path.substring(path.lastIndexOf('/') + 1));
        });
        logger.info("Recurrence schedule cron: today {}, {} series", today, seriesIds.size());

        List<String> created = new ArrayList<>();
        List<String> held = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        List<String> moved = new ArrayList<>();
        for (String seriesId : seriesIds) {
            try {
                Attempt result = runSeries(seriesId, today, now, created);
                if (result.holdReason() != null) {
                    held.add(seriesId);
                }
                if (result.movedToInactive()) {
                    moved.add(seriesId);
                }
            } catch (Exception e) {
                failed.add(seriesId);
                logger.error("Recurrence schedule cron failed for series {}: {}", seriesId, e.getMessage(), e);
            }
        }
        logger.info("Recurrence schedule cron done: created {}, held {}, failed {}, moved to InActive {}",
                created.size(), held.size(), failed.size(), moved.size());
        return new RunResult(created, held, failed, moved);
    }

    /**
     * Creates every due date of one series, for example right after an organiser creates it.
     */
    public SeriesResult runSeries(String seriesId) throws Exception {
        Instant now = clock.instant();
        List<String> created = new ArrayList<>();
        Attempt result = runSeries(seriesId, LocalDate.ofInstant(now, CRON_ZONE), now, created);
        return new SeriesResult(seriesId, created, result.holdReason(), result.movedToInactive());
    }

    private Attempt runSeries(String seriesId, LocalDate today, Instant now, List<String> created) throws Exception {
        // Allocated outside the transaction, so a Firestore retry of an attempt writes the same event ID.
        Map<String, String> eventIdByDate = new HashMap<>();
        Set<String> createdDates = new HashSet<>();
        boolean converted = false;
        for (int attempts = 0; attempts < MAX_ATTEMPTS_PER_SERIES; attempts++) {
            Attempt attempt = FirebaseService.createFirestoreTransaction(
                    transaction -> attempt(seriesId, today, now, eventIdByDate, transaction));
            if (!attempt.cancelledDates().isEmpty()) {
                logger.info("Series {}: cancelled dates {}, because their sessions are in DeletedEvents", seriesId,
                        attempt.cancelledDates());
            }
            switch (attempt.outcome()) {
                case NOT_FOUND -> {
                    logger.warn("Series {} not found; skipping", seriesId);
                    return attempt;
                }
                case HELD -> {
                    logger.error("Series {} publication is held: {} ({})", seriesId, attempt.holdReason(),
                            attempt.holdDetail());
                    logDone(seriesId, attempt);
                    return attempt;
                }
                case CONVERTED -> {
                    if (converted) {
                        throw new IllegalStateException("Series " + seriesId + " converted twice");
                    }
                    converted = true;
                    logger.info("Series {}: converted to the date map", seriesId);
                }
                case CREATED -> {
                    created.add(attempt.eventId());
                    if (!createdDates.add(attempt.date())) {
                        throw new IllegalStateException("Series " + seriesId + " created " + attempt.date() + " twice");
                    }
                    logger.info("Series {}: created event {} for {}, custom links changed: {}", seriesId,
                            attempt.eventId(), attempt.date(), attempt.changedLinks());
                }
                case DONE -> {
                    logDone(seriesId, attempt);
                    return attempt;
                }
            }
        }
        throw new IllegalStateException("Series " + seriesId + " did not finish after " + MAX_ATTEMPTS_PER_SERIES
                + " attempts");
    }

    private static void logDone(String seriesId, Attempt attempt) {
        for (String date : attempt.missedDates()) {
            logger.error("Series {}: date {} was not created on its create date. Check the cron, and tell the "
                    + "organiser if the session will not run.", seriesId, date);
        }
        for (String date : attempt.missedExpiredDates()) {
            logger.warn("Series {}: date {} was never created, because the session had ended "
                    + "by the start of its create date", seriesId, date);
        }
        if (!attempt.inactiveDueDates().isEmpty()) {
            logger.warn("Series {} is in an InActive path and was not run for due dates {}", seriesId,
                    attempt.inactiveDueDates());
        }
        if (!attempt.changedLinks().isEmpty()) {
            logger.info("Series {}: custom links changed: {}", seriesId, attempt.changedLinks());
        }
        if (attempt.movedToInactive()) {
            logger.info("Series {}: moved to InActive, no date can still be created", seriesId);
        }
    }

    enum Outcome {
        NOT_FOUND, HELD, CONVERTED, CREATED, DONE
    }

    record Attempt(Outcome outcome, HoldReason holdReason, String holdDetail, String date, String eventId,
            List<String> changedLinks, List<String> cancelledDates,
            List<String> missedDates, List<String> missedExpiredDates, List<String> inactiveDueDates,
            boolean movedToInactive) {
        static Attempt of(Outcome outcome) {
            return new Attempt(outcome, null, null, null, null, List.of(), List.of(), List.of(), List.of(),
                    List.of(), false);
        }

        static Attempt held(HoldReason reason, String detail) {
            return new Attempt(Outcome.HELD, reason, detail, null, null, List.of(), List.of(), List.of(),
                    List.of(), List.of(), false);
        }

        static Attempt created(String date, String eventId, List<String> changedLinks,
                List<String> cancelledDates) {
            return new Attempt(Outcome.CREATED, null, null, date, eventId, changedLinks,
                    cancelledDates, List.of(), List.of(), List.of(), false);
        }
    }

    /**
     * One transaction. Reads everything first, then does one step: convert the series, create its
     * earliest due date, or, when nothing is due, bring the series up to date.
     */
    private Attempt attempt(String seriesId, LocalDate today, Instant now, Map<String, String> eventIdByDate,
            Transaction transaction) throws Exception {
        List<SeriesCopy> copies = RecurrenceSeriesRepository.readAllCopies(seriesId, transaction);
        if (copies.isEmpty()) {
            return Attempt.of(Outcome.NOT_FOUND);
        }
        if (copies.size() > 1) {
            return Attempt.held(HoldReason.MULTIPLE_COPIES, copies.stream()
                    .map(copy -> copy.ref().getPath()).toList().toString());
        }
        SeriesCopy copy = copies.get(0);
        RecurrenceTemplate template = copy.template();
        NewEventData eventData = template == null ? null : template.getEventData();
        RecurrenceData recurrenceData = template == null ? null : template.getRecurrenceData();
        if (eventData == null || eventData.getStartDate() == null || eventData.getEndDate() == null
                || eventData.getRegistrationDeadline() == null || recurrenceData == null) {
            return Attempt.held(HoldReason.INVALID_DATA,
                    "eventData, its startDate, endDate or registrationDeadline, or recurrenceData is missing");
        }
        Duration duration = RecurrenceScheduleTimes.sessionDuration(eventData.getStartDate(), eventData.getEndDate());

        RecurrenceSchedule schedule = copy.schedule();
        if (schedule == null) {
            if (cutoverDate == null) {
                throw new IllegalStateException("Series " + seriesId + " needs conversion but no cutover date is set");
            }
            // The conversion commits on its own. If it shared a transaction with a creation that fails, the
            // next day's conversion would see the date as missed by the old cron and cancel it.
            Set<String> pastEventIds = new HashSet<>();
            if (recurrenceData.getPastRecurrences() != null) {
                recurrenceData.getPastRecurrences().values().stream().filter(Objects::nonNull)
                        .forEach(pastEventIds::add);
            }
            RecurrenceScheduleConversion.Result result = RecurrenceScheduleConversion.convert(List.of(template),
                    sessionLocations(EventsRepository.getStoredEventsInTransaction(pastEventIds, transaction)),
                    cutoverDate);
            if (result.isHeld()) {
                return Attempt.held(result.holdReason(), result.holdDetail());
            }
            RecurrenceSeriesRepository.update(copy, new SeriesWrite(result.schedule(), now, Map.of(), Map.of()),
                    transaction);
            return Attempt.of(Outcome.CONVERTED);
        }

        Optional<String> oldFieldsChange = RecurrenceScheduleConversion.oldFieldsChanged(template, schedule);
        if (oldFieldsChange.isPresent()) {
            return Attempt.held(HoldReason.OLD_FIELDS_CHANGED, oldFieldsChange.get());
        }

        boolean enabled = Boolean.TRUE.equals(recurrenceData.getRecurrenceEnabled());
        List<LocalDate> due = RecurringEventsCronRules.dueDates(schedule, enabled, duration, today, now);
        List<DocumentSnapshot> links = CustomEventLinksService.getEventLinkDocumentsPointedToRecurrence(
                eventData.getOrganiserId(), seriesId, transaction);
        Set<String> eventIds = createdEventIds(schedule);
        Map<String, StoredEvent> storedEvents = links.isEmpty()
                ? EventsRepository.getArchivedEventsInTransaction(eventIds, transaction)
                : EventsRepository.getStoredEventsInTransaction(eventIds, transaction);
        RecurrenceSchedule reconciled = cancelDeletedSessions(schedule, storedEvents);
        String reservationProblem = null;
        if (!due.isEmpty() && copy.isActive()) {
            try {
                ReservedSlotService.validateReservedCapacity(reconciled.getReservedSlots(), eventData.getEventTicketTypes());
            } catch (IllegalArgumentException e) {
                // A hold on new sessions must not stop cancellations or link updates for existing sessions.
                reservationProblem = e.getMessage();
            }
            if (reservationProblem == null) {
                return createSession(seriesId, copy, eventData, reconciled, due.get(0), now, storedEvents, links,
                        eventIdByDate, transaction);
            }
        }

        List<String> missed = new ArrayList<>();
        List<String> missedExpired = new ArrayList<>();
        for (LocalDate date : RecurringEventsCronRules.firstMissedDayDates(reconciled, enabled, today)) {
            (RecurringEventsCronRules.isExpiredAtCreate(reconciled, date, duration) ? missedExpired : missed)
                    .add(date.toString());
        }
        List<String> inactiveDue = due.stream().map(LocalDate::toString).toList();
        // A session can start while this run waits for another transaction to update the link.
        List<String> changedLinks = links.isEmpty() ? List.of() : RecurrenceCustomLinkResolver.pointLinks(links,
                RecurrenceCustomLinkResolver.resolveTarget(
                        linkSessions(reconciled, storedEvents, null, null), clock.instant()),
                transaction);
        boolean move = copy.isActive() && !RecurringEventsCronRules.hasDateThatCanStillBeCreated(reconciled, duration, now)
                && !hasMissedReportAhead(reconciled, enabled, today);
        if (move) {
            RecurrenceSeriesRepository.move(copy, false, copy.isPrivate(), new SeriesWrite(
                    nextVersion(reconciled), now, Map.of(), Map.of("recurrenceEnabled", false)), transaction);
        } else if (!reconciled.equals(schedule) || !oldFieldsMatch(recurrenceData, reconciled, duration, now)) {
            RecurrenceSeriesRepository.update(copy, new SeriesWrite(nextVersion(reconciled), now, Map.of(), Map.of()),
                    transaction);
        }
        if (reservationProblem != null) {
            return new Attempt(Outcome.HELD, HoldReason.INVALID_DATA, reservationProblem, null, null, changedLinks,
                    cancelledDates(schedule, reconciled), missed, missedExpired, List.of(), move);
        }
        return new Attempt(Outcome.DONE, null, null, null, null, changedLinks,
                cancelledDates(schedule, reconciled), missed, missedExpired, inactiveDue, move);
    }

    private Attempt createSession(String seriesId, SeriesCopy copy, NewEventData eventData,
            RecurrenceSchedule schedule, LocalDate date, Instant now,
            Map<String, StoredEvent> storedEvents, List<DocumentSnapshot> links, Map<String, String> eventIdByDate,
            Transaction transaction) throws Exception {
        List<DocumentReference> collections =
                EventCollectionsService.getEventCollectionDocumentsContainingRecurringTemplate(seriesId, transaction);

        String eventId = eventIdByDate.computeIfAbsent(date.toString(), ignored -> EventIdGenerator.newEventId());
        RecurrenceSessionEventData event = sessionEvent(eventData, schedule, date, seriesId);
        NewEventBooking booking = ReservedSlotService.bookReservedSlotsOnNewEvent(event, schedule.getReservedSlots());

        RecurrenceSchedule updated = markCreated(schedule, date, eventId);
        Optional<String> linkTarget = links.isEmpty() ? Optional.empty() : RecurrenceCustomLinkResolver.resolveTarget(
                linkSessions(updated, storedEvents, date, event.getStartDate()), clock.instant());

        CreateEventHandler.createEvent(event, transaction, eventId);
        ReservedSlotService.writeNewEventBooking(eventId, booking, RecurrenceScheduleTimes.toTimestamp(now),
                transaction);
        EventCollectionsService.addEventToEventCollections(collections, eventId, transaction);
        List<String> changedLinks = RecurrenceCustomLinkResolver.pointLinks(links, linkTarget, transaction);
        RecurrenceSeriesRepository.update(copy, new SeriesWrite(updated, now, Map.of(), Map.of()), transaction);
        return Attempt.created(date.toString(), eventId, changedLinks,
                cancelledDates(copy.schedule(), schedule));
    }

    /**
     * The event of a new session: a copy of the base event at the date's start, with the base event's
     * length and registration deadline offset.
     */
    static RecurrenceSessionEventData sessionEvent(NewEventData baseEvent, RecurrenceSchedule schedule,
            LocalDate date, String seriesId) {
        RecurrenceSessionEventData event;
        try {
            event = JavaUtils.objectMapper.readValue(JavaUtils.objectMapper.writeValueAsString(baseEvent),
                    RecurrenceSessionEventData.class);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to copy the base event of series " + seriesId, e);
        }
        Timestamp start = RecurrenceScheduleTimes.toTimestamp(RecurrenceScheduleTimes.startInstant(schedule, date));
        // The same millisecond arithmetic as the old cron, so both give the same end and deadline.
        long startMillis = start.toSqlTimestamp().getTime();
        long baseStartMillis = baseEvent.getStartDate().toSqlTimestamp().getTime();
        Duration duration = RecurrenceScheduleTimes.sessionDuration(baseEvent.getStartDate(), baseEvent.getEndDate());
        long deadlineMillis = baseEvent.getRegistrationDeadline().toSqlTimestamp().getTime() - baseStartMillis;
        event.setStartDate(start);
        event.setEndDate(Timestamp.ofTimeMicroseconds((startMillis + duration.toMillis()) * 1000));
        event.setRegistrationDeadline(Timestamp.ofTimeMicroseconds((startMillis + deadlineMillis) * 1000));
        event.setRecurrenceTemplateId(seriesId);
        event.setRecurrenceDate(date.toString());
        return event;
    }

    /**
     * Marks {@code date} as created with {@code eventId}, and increases the version.
     */
    static RecurrenceSchedule markCreated(RecurrenceSchedule schedule, LocalDate date, String eventId) {
        Map<String, RecurrenceDate> dates = new HashMap<>(schedule.getDates());
        dates.put(date.toString(), RecurrenceDate.builder().status(RecurrenceDateStatus.CREATED).eventId(eventId)
                .build());
        return nextVersion(schedule.toBuilder().dates(dates).build());
    }

    /**
     * A created date whose event is in DeletedEvents and not live becomes cancelled; it keeps its event
     * ID. Old browser tabs can still delete a session without the series.
     */
    static RecurrenceSchedule cancelDeletedSessions(RecurrenceSchedule schedule, Map<String, StoredEvent> storedEvents) {
        Map<String, RecurrenceDate> dates = new HashMap<>(schedule.getDates());
        schedule.getDates().forEach((date, recurrenceDate) -> {
            StoredEvent stored = recurrenceDate.getEventId() == null ? null : storedEvents.get(recurrenceDate.getEventId());
            if (recurrenceDate.getStatus() == RecurrenceDateStatus.CREATED && stored != null
                    && stored.hasDeletedCopy() && !stored.hasEventCopy()) {
                dates.put(date, recurrenceDate.toBuilder().status(RecurrenceDateStatus.CANCELLED).build());
            }
        });
        return schedule.toBuilder().dates(dates).build();
    }

    /**
     * The created sessions that a custom link can open: live events, at their actual start. A session
     * created in this transaction is not written yet, so {@code newDate} and {@code newStart} give it.
     */
    static List<Session> linkSessions(RecurrenceSchedule schedule, Map<String, StoredEvent> storedEvents,
            LocalDate newDate, Timestamp newStart) {
        List<Session> sessions = new ArrayList<>();
        schedule.getDates().forEach((date, recurrenceDate) -> {
            if (recurrenceDate.getStatus() != RecurrenceDateStatus.CREATED || recurrenceDate.getEventId() == null) {
                return;
            }
            if (newDate != null && date.equals(newDate.toString())) {
                sessions.add(new Session(date, recurrenceDate.getEventId(), toInstant(newStart)));
                return;
            }
            StoredEvent stored = storedEvents.get(recurrenceDate.getEventId());
            if (stored != null && stored.hasEventCopy() && stored.startDate() != null) {
                sessions.add(new Session(date, recurrenceDate.getEventId(), toInstant(stored.startDate())));
            }
        });
        return sessions;
    }

    public static Optional<String> resolveLinkTarget(RecurrenceSchedule schedule, Clock clock, Transaction transaction)
            throws Exception {
        Map<String, StoredEvent> storedEvents = EventsRepository.getStoredEventsInTransaction(
                createdEventIds(schedule), transaction);
        return RecurrenceCustomLinkResolver.resolveTarget(linkSessions(schedule, storedEvents, null, null), clock.instant());
    }

    /**
     * A scheduled date, with generation on, whose create date is today or later: it can still become
     * missed, and its report needs generation on, so the series stays Active until that day.
     */
    static boolean hasMissedReportAhead(RecurrenceSchedule schedule, boolean recurrenceEnabled, LocalDate today) {
        return recurrenceEnabled && schedule.getDates().entrySet().stream().anyMatch(entry ->
                entry.getValue().getStatus() == RecurrenceDateStatus.SCHEDULED
                        && !RecurringEventsCronRules.createDate(schedule, LocalDate.parse(entry.getKey()))
                                .isBefore(today));
    }

    private static boolean oldFieldsMatch(RecurrenceData recurrenceData, RecurrenceSchedule schedule,
            Duration duration, Instant now) {
        // A session can end without a change to the date map.
        var projected = OldFieldProjection.project(schedule, duration, now);
        Map<String, String> pastRecurrences = recurrenceData.getPastRecurrences() == null
                ? Map.of() : recurrenceData.getPastRecurrences();
        List<Timestamp> allRecurrences = recurrenceData.getAllRecurrences() == null
                ? List.of() : recurrenceData.getAllRecurrences();
        return projected.allRecurrences().equals(allRecurrences) && projected.pastRecurrences().equals(pastRecurrences);
    }

    private static Set<String> createdEventIds(RecurrenceSchedule schedule) {
        Set<String> eventIds = new HashSet<>();
        schedule.getDates().values().forEach(recurrenceDate -> {
            if (recurrenceDate.getStatus() == RecurrenceDateStatus.CREATED && recurrenceDate.getEventId() != null) {
                eventIds.add(recurrenceDate.getEventId());
            }
        });
        return eventIds;
    }

    private static List<String> cancelledDates(RecurrenceSchedule before, RecurrenceSchedule after) {
        return after.getDates().entrySet().stream()
                .filter(entry -> entry.getValue().getStatus() == RecurrenceDateStatus.CANCELLED
                        && before.getDates().get(entry.getKey()).getStatus() != RecurrenceDateStatus.CANCELLED)
                .map(Map.Entry::getKey).sorted().toList();
    }

    private static RecurrenceSchedule nextVersion(RecurrenceSchedule schedule) {
        long version = schedule.getVersion() == null ? 0L : schedule.getVersion();
        return schedule.toBuilder().version(version + 1).build();
    }

    private static Map<String, SessionLocation> sessionLocations(Map<String, StoredEvent> storedEvents) {
        Map<String, SessionLocation> locations = new HashMap<>();
        storedEvents.forEach((eventId, stored) -> locations.put(eventId,
                stored.hasEventCopy() ? SessionLocation.LIVE : SessionLocation.DELETED));
        return locations;
    }

    private static Instant toInstant(Timestamp timestamp) {
        return Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
    }
}
