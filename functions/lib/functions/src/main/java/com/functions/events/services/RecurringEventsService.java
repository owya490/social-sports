package com.functions.events.services;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.functions.emails.EmailService;
import com.functions.events.exceptions.RecurrenceTemplateConflictException;
import com.functions.events.exceptions.RecurrenceTemplateNotFoundException;
import com.functions.events.models.EventTicketType;
import com.functions.events.models.NewEventData;
import com.functions.events.models.NewRecurrenceData;
import com.functions.events.models.RecurrenceData;
import com.functions.events.models.RecurrenceDate;
import com.functions.events.models.RecurrenceDateStatus;
import com.functions.events.models.RecurrencePattern;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.RecurrenceTemplate;
import com.functions.events.models.ReservedSlot;
import com.functions.events.models.requests.CreateRecurrenceSeriesRequest;
import com.functions.events.models.requests.UpdateRecurrenceSeriesRequest;
import com.functions.events.models.responses.DeleteRecurrenceSessionResponse;
import com.functions.events.repositories.CustomEventLinksRepository;
import com.functions.events.repositories.EventCollectionsRepository;
import com.functions.events.repositories.EventsRepository;
import com.functions.events.repositories.RecurrenceSeriesRepository;
import com.functions.events.repositories.RecurrenceSeriesRepository.SeriesCopy;
import com.functions.events.repositories.RecurrenceSeriesRepository.SeriesWrite;
import com.functions.events.repositories.RecurrenceTemplateRepository;
import com.functions.events.utils.RecurrenceScheduleTimes;
import com.functions.firebase.services.FirebaseService;
import com.functions.firebase.services.FirebaseService.CollectionPaths;
import com.functions.global.exceptions.AuthorizationException;
import com.functions.global.exceptions.NotFoundException;
import com.functions.global.services.EventAuthorizationService;
import com.functions.users.models.PrivateUserData;
import com.functions.users.repositories.UserProvisioningRepository;
import com.functions.users.services.Users;
import com.functions.utils.JavaUtils;
import com.functions.utils.TimeUtils;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.FieldValue;
import com.google.cloud.firestore.Transaction;
import com.google.common.annotations.VisibleForTesting;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

public class RecurringEventsService {
    private static final Logger logger = LoggerFactory.getLogger(RecurringEventsService.class);
    private static final ObjectMapper seriesEventDataMapper = JavaUtils.objectMapper.copy()
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT);
    private static final DateTimeFormatter deletedAtFormat = new DateTimeFormatterBuilder().appendInstant(3).toFormatter();

    // Returns Map.Entry<RecurrenceTemplateId, EventId>
    public static Optional<Map.Entry<String, String>> createRecurrenceTemplate(NewEventData newEventData, NewRecurrenceData newRecurrenceData) {
        // Calculate all future recurrence Dates
        RecurrenceData recurrenceData = calculateRecurrenceDataForCreate(newRecurrenceData, newEventData.getStartDate());
        RecurrenceTemplate recurrenceTemplate = RecurrenceTemplate.builder()
                .eventData(newEventData)
                .recurrenceData(recurrenceData)
                .build();

        // Place content in the firestore database
        try {
            String recurrenceTemplateId = RecurrenceTemplateRepository.createRecurrenceTemplate(newEventData.getIsActive(), newEventData.getIsPrivate(), recurrenceTemplate);
            // Update User Data to add recurrence Template
            PrivateUserData privateUserData = Users.getPrivateUserDataById(newEventData.getOrganiserId());
            List<String> recurrenceTemplates = privateUserData.getRecurrenceTemplates();
            recurrenceTemplates.add(recurrenceTemplateId);
            privateUserData.setRecurrenceTemplates(recurrenceTemplates);
            Users.updatePrivateUserData(newEventData.getOrganiserId(), privateUserData);
            // Create the first event iteration
            String eventId = RecurringEventsCronService.createEventsFromRecurrenceTemplates(LocalDate.now(), recurrenceTemplateId, true).stream().findFirst().orElseThrow(() -> new Exception("Failed to create initial event for recurrence template: " + recurrenceTemplateId));
            logger.info("Successfully created new Recurrence Template {}", recurrenceTemplateId);
            return Optional.of(Map.entry(recurrenceTemplateId, eventId));
        } catch (Exception e) {
            logger.error("Error when creating new Recurrence Template", e);
            return Optional.empty();
        }
    }

    public static Optional<String> updateRecurrenceTemplate(String recurrenceTemplateId,
            RecurrenceTemplate currentRecurrenceTemplate, NewEventData newEventData,
            NewRecurrenceData newRecurrenceData) {
        logger.info("Recurrence template found {} {}", recurrenceTemplateId, currentRecurrenceTemplate);
        Map<String, String> pastRecurrences = currentRecurrenceTemplate.getRecurrenceData().getPastRecurrences();

        if (newEventData == null) {
            newEventData = currentRecurrenceTemplate.getEventData();
        }
        if (newRecurrenceData == null) {
            newRecurrenceData = currentRecurrenceTemplate.getRecurrenceData().extractNewRecurrenceData();
        }

        // Calculate all future recurrence Dates
        RecurrenceData recurrenceData = calculateRecurrenceData(newRecurrenceData, newEventData.getStartDate(), pastRecurrences, false);
        RecurrenceTemplate recurrenceTemplate = RecurrenceTemplate.builder()
                .eventData(newEventData)
                .recurrenceData(recurrenceData)
                .build();

        // Place content in the firestore database
        try {
            String templateId = RecurrenceTemplateRepository.updateRecurrenceTemplate(recurrenceTemplateId, recurrenceTemplate);
            logger.info("Successfully updated Recurrence Template {} {}", recurrenceTemplateId, recurrenceTemplate);

            // Check is recurrence is being reactivated
            boolean isRecurrenceActive = recurrenceTemplate.getEventData().getIsActive();
            if (!isRecurrenceActive) {
                List<Timestamp> allRecurrences = recurrenceTemplate.getRecurrenceData().getAllRecurrences();
                if (!allRecurrences.isEmpty()) {
                    Timestamp lastRecurrence = allRecurrences.get(allRecurrences.size() - 1);
                    // If the lastRecurrence is in the future, we have re-enabled the Recurring Events
                    if (lastRecurrence.getSeconds() > Timestamp.now().getSeconds()) {
                        RecurrenceTemplateRepository.moveRecurrenceTemplateToActive(recurrenceTemplateId, recurrenceTemplate);
                        logger.info("Successfully moved Recurrence Template {} to active", recurrenceTemplateId);
                    }
                }
            }

            return Optional.of(templateId);
        } catch (ExecutionException | InterruptedException e) {
            logger.error("Error when updating Recurrence Template {}", recurrenceTemplateId, e);
            return Optional.empty();
        }
    }

    public static void createRecurrenceSeries(CreateRecurrenceSeriesRequest request, String uid, Clock clock)
            throws Exception {
        String id = request.recurrenceTemplateId();
        if (id == null || !id.matches("[A-Za-z0-9_-]{1,128}") || id.matches("__.*__")) {
            throw new IllegalArgumentException("A valid recurrenceTemplateId is required");
        }
        // Publication can change the schedule and deactivate the series before the client retries.
        String requestHash = request.requestHash();
        Instant now = clock.instant();
        FirebaseService.createFirestoreTransaction(transaction -> {
            List<SeriesCopy> copies = RecurrenceSeriesRepository.readForCreate(id, transaction);
            if (!copies.isEmpty()) {
                SeriesCopy stored;
                try {
                    stored = requireConvertedSeries(id, copies, uid);
                } catch (AuthorizationException | RecurrenceTemplateConflictException e) {
                    throw new RecurrenceTemplateConflictException(id, "A recurrence series with this ID already exists");
                }
                if (!requestHash.equals(stored.data().get("createRequestHash"))) {
                    throw new RecurrenceTemplateConflictException(id,
                            "This series already exists. Open it to review or change the saved details.");
                }
                return null;
            }

            Map<String, Object> fields = request.eventData();
            if (fields == null) {
                throw new IllegalArgumentException("eventData is required");
            }
            if (fields.containsKey("organiserId") && !uid.equals(fields.get("organiserId"))) {
                throw new AuthorizationException("You are not allowed to create a series for another organiser");
            }
            boolean isPrivate = requireSeriesPrivacy(fields.get("isPrivate"));
            NewEventData eventData = seriesEventDataMapper.convertValue(fields, NewEventData.class);
            eventData.setOrganiserId(uid);
            validateSeriesEventData(eventData, fields.keySet(), true);
            RecurrenceSchedule schedule = newSeriesSchedule(request, eventData, now);

            Map<String, Object> recurrenceData = new HashMap<>();
            recurrenceData.put("recurrenceEnabled", request.recurrenceEnabled());
            // The legacy count excludes the initial date.
            recurrenceData.put("recurrenceAmount", schedule.getDates().size() - 1);
            RecurrenceData.Frequency frequency = request.pattern() == null ? null : request.pattern().getFrequency();
            // The rollback editor requires a frequency even when the organiser picked dates by hand.
            recurrenceData.put("frequency", (frequency == null ? RecurrenceData.Frequency.WEEKLY : frequency).name());
            SeriesWrite write = new SeriesWrite(schedule, now, Map.of(), recurrenceData);
            RecurrenceSeriesRepository.create(id, isPrivate, JavaUtils.toMap(eventData), write, requestHash, transaction);
            Users.addRecurrenceTemplate(uid, id, transaction);
            return null;
        });
    }

    @VisibleForTesting
    static RecurrenceSchedule newSeriesSchedule(CreateRecurrenceSeriesRequest request, NewEventData eventData,
            Instant now) {
        if (request.dates() == null || request.dates().isEmpty() || request.dates().size() > 99) {
            throw new IllegalArgumentException("A new series needs from 1 to 99 dates");
        }
        if (request.timeZone() == null || !ZoneId.getAvailableZoneIds().contains(request.timeZone())) {
            throw new IllegalArgumentException("timeZone must be an IANA time zone");
        }
        if (request.startTime() == null || request.createDaysBefore() == null || request.recurrenceEnabled() == null) {
            throw new IllegalArgumentException("startTime, createDaysBefore and recurrenceEnabled are required");
        }
        if (eventData.getStartDate() == null || eventData.getEndDate() == null
                || eventData.getRegistrationDeadline() == null) {
            throw new IllegalArgumentException("eventData needs startDate, endDate and registrationDeadline");
        }

        Map<String, RecurrenceDate> dates = new HashMap<>();
        RecurrenceDate scheduled = new RecurrenceDate(RecurrenceDateStatus.SCHEDULED, null);
        seriesDateKeys(request.dates()).forEach(date -> dates.put(date, scheduled));
        RecurrenceSchedule.RecurrenceScheduleBuilder builder = RecurrenceSchedule.builder()
                .dates(dates).timeZone(request.timeZone()).version(1L);
        applySeriesSettings(builder, request.startTime(), request.createDaysBefore(), request.reservedSlots(),
                request.pattern());
        RecurrenceSchedule schedule = builder.build();
        ReservedSlotService.validateReservedCapacity(schedule.getReservedSlots(), eventData.getEventTicketTypes());
        Duration duration = RecurrenceScheduleTimes.sessionDuration(eventData.getStartDate(), eventData.getEndDate());
        validateNewSeriesDates(schedule, dates.keySet(), now, duration);
        return schedule;
    }

    public static void updateRecurrenceSeries(UpdateRecurrenceSeriesRequest request, String uid, Clock clock)
            throws Exception {
        String id = request.recurrenceTemplateId();
        if (request.version() == null) {
            throw new RecurrenceTemplateConflictException(id, "This page is out of date. Refresh the page and try again.");
        }
        Instant now = clock.instant();
        FirebaseService.createFirestoreTransaction(transaction -> {
            SeriesCopy copy = requireConvertedSeries(id, RecurrenceSeriesRepository.readAllCopies(id, transaction), uid);
            NewEventData storedEventData = copy.template().getEventData();
            Map<String, Object> patch = request.eventData();
            if (patch != null && patch.containsKey("organiserId")
                    && !Objects.equals(patch.get("organiserId"), storedEventData.getOrganiserId())) {
                throw new AuthorizationException("A recurrence series cannot be transferred to another organiser");
            }
            RecurrenceSchedule stored = copy.schedule();
            if (!request.version().equals(stored.getVersion())) {
                throw new RecurrenceTemplateConflictException(id, "The series changed. Refresh the page and try again");
            }
            requireUnchangedOldFields(copy);

            Map<String, Object> eventDataFields = changedEventDataFields(patch, copy);
            Boolean newPrivacy = (Boolean) eventDataFields.remove("isPrivate");
            boolean isPrivate = newPrivacy == null ? copy.isPrivate() : newPrivacy;
            RecurrenceSchedule schedule = mergeSeriesSchedule(stored, request, now, storedEventData,
                    (Timestamp) eventDataFields.get("endDate"));
            boolean addsOrRestoresDates = !addedOrRestoredDates(stored, schedule).isEmpty();
            RecurrenceData storedRecurrenceData = copy.template().getRecurrenceData();
            boolean startsGeneration = Boolean.TRUE.equals(request.recurrenceEnabled())
                    && !Boolean.TRUE.equals(storedRecurrenceData.getRecurrenceEnabled());
            boolean publishesEarlier = request.createDaysBefore() != null
                    && request.createDaysBefore() > stored.getCreateDaysBefore();
            // Unrelated edits must still work on legacy series with incomplete inventory.
            Object changedTickets = eventDataFields.get("eventTicketTypes");
            if (addsOrRestoresDates || startsGeneration || publishesEarlier
                    || request.reservedSlots() != null || changedTickets != null) {
                Map<String, EventTicketType> tickets = changedTickets != null
                        ? seriesEventDataMapper.convertValue(changedTickets, new TypeReference<>() {})
                        : storedEventData.getEventTicketTypes();
                ReservedSlotService.validateReservedCapacity(schedule.getReservedSlots(), tickets);
            }
            boolean reactivate = !copy.isActive() && addsOrRestoresDates;
            Map<String, Object> recurrenceDataFields = new HashMap<>();
            Boolean enabled = request.recurrenceEnabled();
            if (enabled == null && reactivate) {
                enabled = true;
            }
            if (enabled != null && !enabled.equals(storedRecurrenceData.getRecurrenceEnabled())) {
                recurrenceDataFields.put("recurrenceEnabled", enabled);
            }
            RecurrenceData.Frequency frequency = request.pattern() == null ? null : request.pattern().getFrequency();
            if (frequency != null && frequency != storedRecurrenceData.getFrequency()) {
                recurrenceDataFields.put("frequency", frequency.name());
            }

            SeriesWrite write = new SeriesWrite(schedule, now, eventDataFields, recurrenceDataFields);
            if (reactivate || isPrivate != copy.isPrivate()) {
                RecurrenceSeriesRepository.move(copy, copy.isActive() || reactivate, isPrivate, write, transaction);
            } else {
                RecurrenceSeriesRepository.update(copy, write, transaction);
            }
            return null;
        });
    }

    public static RecurrenceSchedule readRecurrenceSeriesSchedule(String id, String uid)
            throws ExecutionException, InterruptedException {
        return requireConvertedSeries(id, RecurrenceSeriesRepository.readAllCopies(id), uid).schedule();
    }

    public static DeleteRecurrenceSessionResponse deleteRecurrenceSession(String eventId, String uid, Clock clock) throws Exception {
        String fallbackEmail = UserProvisioningRepository.getAuthUser(uid).getEmail();
        DocumentReference archive = FirebaseService.getFirestore().collection(CollectionPaths.DELETED_EVENTS).document(eventId);
        DocumentReference pending = archive.collection("notifications").document("cancellation");
        DeleteRecurrenceSessionResponse result = FirebaseService.createFirestoreTransaction(
                transaction -> archiveRecurrenceSession(archive, uid, fallbackEmail, clock, pending, transaction));
        if (result != DeleteRecurrenceSessionResponse.DELETED) {
            return result;
        }
        return EmailService.sendRecurrenceSessionDeleteEmails(eventId, uid, pending);
    }

    private static DeleteRecurrenceSessionResponse archiveRecurrenceSession(DocumentReference archiveRef, String uid,
            String fallbackEmail, Clock clock, DocumentReference pending, Transaction transaction) throws Exception {
        String eventId = archiveRef.getId();
        List<DocumentSnapshot> events = EventsRepository.readEventCopiesInTransaction(List.of(eventId), true, transaction);
        if (events.isEmpty()) {
            throw new NotFoundException("Event not found: " + eventId);
        }
        if (events.size() > 1) {
            throw new RecurrenceTemplateConflictException(null, "Event has multiple copies. Contact support");
        }
        DocumentSnapshot event = events.get(0);
        EventAuthorizationService.requireMatchingUser(uid, event.getString("organiserId"),
                "You are not allowed to delete this event");
        if (isArchivedEvent(event)) {
            return resumeDeleteEmails(pending, uid, clock, transaction);
        }

        DocumentSnapshot privateUser = UserProvisioningRepository.verifyPrivateProfile(transaction, uid);
        DocumentSnapshot publicUser = UserProvisioningRepository.verifyPublicProfile(transaction, uid);
        if (!privateUser.exists() || !publicUser.exists()) {
            throw new IllegalStateException("Organiser profile is missing for event " + eventId);
        }
        var match = findSessionSeries(event, privateUser, transaction);
        if (match == null) {
            return DeleteRecurrenceSessionResponse.ORDINARY_EVENT;
        }
        SeriesCopy copy = match.getKey();
        NewEventData seriesEvent = copy.template().getEventData();
        EventAuthorizationService.requireMatchingUser(uid, seriesEvent == null ? null : seriesEvent.getOrganiserId(),
                "You are not allowed to delete a session of this series");
        RecurrenceSchedule schedule = copy.schedule();
        String date = match.getValue();
        RecurrenceDate session = schedule == null ? null : schedule.getDates().get(date);
        List<DocumentSnapshot> links = List.of();
        Optional<String> linkTarget = Optional.empty();
        SeriesWrite seriesWrite = null;
        if (schedule != null) {
            requireUnchangedOldFields(copy);
            if (session == null || session.getStatus() != RecurrenceDateStatus.CREATED) {
                throw new NotFoundException("Created series session not found: " + eventId);
            }
            Map<String, RecurrenceDate> dates = new HashMap<>(schedule.getDates());
            dates.put(date, new RecurrenceDate(RecurrenceDateStatus.CANCELLED, eventId));
            RecurrenceSchedule updated = schedule.toBuilder().dates(dates).version(schedule.getVersion() + 1).build();
            links = CustomEventLinksService.getEventLinkDocumentsPointedToRecurrence(uid, copy.seriesId(), transaction);
            if (!links.isEmpty()) {
                var sessions = remainingLinkSessions(copy.seriesId(), updated, transaction);
                linkTarget = RecurrenceCustomLinkResolver.resolveTarget(sessions, clock.instant());
            }
            seriesWrite = new SeriesWrite(updated, clock.instant(), Map.of(), Map.of());
        }

        Instant now = clock.instant();
        String contactEmail = privateUser.getString("contactInformation.email");
        String organiserEmail = contactEmail == null || contactEmail.isBlank() ? fallbackEmail : contactEmail;
        Map<String, Object> archive = new HashMap<>(event.getData());
        archive.put("userEmail", organiserEmail);
        archive.put("deletedAt", deletedAtFormat.format(now));
        Object upcomingEvents = publicUser.get("publicUpcomingOrganiserEvents");
        boolean removeUpcoming = upcomingEvents != null && ((List<?>) upcomingEvents).contains(eventId);

        transaction.create(archiveRef, archive);
        // Old browser archives have no server notification record and must never trigger another send.
        transaction.create(pending, Map.of("organiserId", uid, "deletedAt", deletedAtFormat.format(now),
                "organiserEmail", organiserEmail == null ? "" : organiserEmail, "retryAt", retryTime(now)));
        transaction.delete(event.getReference());
        transaction.update(privateUser.getReference(), "organiserEvents", FieldValue.arrayRemove(eventId),
                "deletedEvents", FieldValue.arrayUnion(eventId));
        if (removeUpcoming) {
            transaction.update(publicUser.getReference(), "publicUpcomingOrganiserEvents", FieldValue.arrayRemove(eventId));
        }
        if (seriesWrite != null) {
            RecurrenceSeriesRepository.update(copy, seriesWrite, transaction);
            CustomEventLinksRepository.pointLinks(links, linkTarget, transaction);
        }
        return DeleteRecurrenceSessionResponse.DELETED;
    }

    private static DeleteRecurrenceSessionResponse resumeDeleteEmails(DocumentReference pending, String uid,
            Clock clock, Transaction transaction) throws Exception {
        DocumentSnapshot progress = transaction.get(pending).get();
        if (!progress.exists()) {
            return DeleteRecurrenceSessionResponse.ALREADY_DELETED;
        }
        EventAuthorizationService.requireMatchingUser(uid, progress.getString("organiserId"),
                "You are not allowed to send these notifications");
        Instant now = clock.instant();
        // Loops retains keys for 24 hours. Leave time for the full batch after a lost acknowledgement.
        if (Boolean.TRUE.equals(progress.getBoolean("reviewRequired"))
                || !now.plusSeconds(300).isBefore(Instant.parse(progress.getString("deletedAt")).plus(Duration.ofDays(1)))) {
            return DeleteRecurrenceSessionResponse.EMAIL_REVIEW_REQUIRED;
        }
        Timestamp retryAt = progress.getTimestamp("retryAt");
        if (retryAt != null && retryAt.toSqlTimestamp().toInstant().isAfter(now)) {
            return DeleteRecurrenceSessionResponse.EMAIL_INCOMPLETE;
        }
        transaction.update(pending, "retryAt", retryTime(now));
        return DeleteRecurrenceSessionResponse.DELETED;
    }

    private static Timestamp retryTime(Instant now) {
        // Allow recovery after the function timeout without starting two senders at once.
        return RecurrenceScheduleTimes.toTimestamp(now.plusSeconds(300));
    }

    private static Map.Entry<SeriesCopy, String> findSessionSeries(DocumentSnapshot event, DocumentSnapshot privateUser,
            Transaction transaction) throws Exception {
        String eventId = event.getId();
        Set<String> candidates = new HashSet<>();
        if (event.get("recurrenceTemplateId") instanceof String backlink && !backlink.isBlank()
                && !backlink.contains("/")) {
            candidates.add(backlink);
        }
        // The list is only a hint, so a bad value must not stop the organiser from deleting events.
        Object listed = privateUser.get("recurrenceTemplates");
        if (listed instanceof List<?> templateIds) {
            for (Object templateId : templateIds) {
                if (templateId instanceof String id && !id.isBlank() && !id.contains("/")) {
                    candidates.add(id);
                } else {
                    logger.warn("Skipping an invalid series ID on the organiser profile. eventId={}", eventId);
                }
            }
        } else if (listed != null) {
            logger.warn("Ignoring a series list that is not a list on the organiser profile. eventId={}", eventId);
        }
        Map.Entry<SeriesCopy, String> match = null;
        boolean backlinkExists = false;
        for (DocumentSnapshot candidate : RecurrenceSeriesRepository.readSessionCandidates(privateUser.getId(), candidates,
                transaction)) {
            String id = candidate.getId();
            backlinkExists |= id.equals(event.get("recurrenceTemplateId"));
            List<String> dates = sessionDates(candidate, eventId);
            if (dates.isEmpty()) {
                continue;
            }
            // An unconverted series is not written, so its second copy does not make the delete unsafe.
            if (match != null && match.getKey().seriesId().equals(id) && match.getKey().schedule() == null
                    && dates.size() == 1) {
                continue;
            }
            List<SeriesCopy> copies = RecurrenceSeriesRepository.readAllCopies(id, transaction);
            if (match != null || dates.size() != 1
                    || (copies.size() != 1 && copies.stream().anyMatch(copy -> copy.schedule() != null))) {
                throw new RecurrenceTemplateConflictException(id, "The series session is ambiguous. Contact support");
            }
            match = Map.entry(copies.get(0), dates.get(0));
        }
        if (match == null && backlinkExists) {
            throw new RecurrenceTemplateConflictException(event.getString("recurrenceTemplateId"),
                    "The series does not contain this session");
        }
        return match;
    }

    private static List<String> sessionDates(DocumentSnapshot candidate, String eventId) {
        List<String> dates = new ArrayList<>();
        if (candidate.get("schedule.dates") instanceof Map<?, ?> schedule) {
            schedule.forEach((date, value) -> {
                if (value instanceof Map<?, ?> session && eventId.equals(session.get("eventId"))) {
                    dates.add((String) date);
                }
            });
        }
        // A legacy cron entry missing from a converted schedule must go through the rollback guard.
        if (dates.isEmpty() && candidate.get("recurrenceData.pastRecurrences") instanceof Map<?, ?> past) {
            past.forEach((date, id) -> {
                if (eventId.equals(id)) {
                    dates.add((String) date);
                }
            });
        }
        return dates;
    }

    private static List<RecurrenceCustomLinkResolver.Session> remainingLinkSessions(String seriesId,
            RecurrenceSchedule schedule, Transaction transaction) throws Exception {
        Map<String, String> datesByEvent = new HashMap<>();
        schedule.getDates().forEach((date, session) -> {
            if (session.getStatus() == RecurrenceDateStatus.CREATED
                    && datesByEvent.putIfAbsent(session.getEventId(), date) != null) {
                throw new RecurrenceTemplateConflictException(seriesId, "The series session is ambiguous. Contact support");
            }
        });
        List<RecurrenceCustomLinkResolver.Session> sessions = new ArrayList<>();
        for (DocumentSnapshot event : EventsRepository.readEventCopiesInTransaction(datesByEvent.keySet(), false, transaction)) {
            String date = datesByEvent.remove(event.getId());
            if (date == null) {
                throw new RecurrenceTemplateConflictException(seriesId, "Event has multiple copies. Contact support");
            }
            Timestamp start = event.getTimestamp("startDate");
            if (start == null) {
                throw new RecurrenceTemplateConflictException(seriesId, "Session has no start date. Contact support");
            }
            sessions.add(new RecurrenceCustomLinkResolver.Session(date, event.getId(), start.toSqlTimestamp().toInstant()));
        }
        return sessions;
    }

    private static boolean isArchivedEvent(DocumentSnapshot event) {
        return CollectionPaths.DELETED_EVENTS.equals(event.getReference().getParent().getId());
    }

    private static void requireUnchangedOldFields(SeriesCopy copy) {
        RecurrenceScheduleConversion.oldFieldsChanged(copy.template(), copy.schedule()).ifPresent(detail -> {
            logger.error("Recurrence series {} is held: OLD_FIELDS_CHANGED: {}", copy.seriesId(), detail);
            throw new RecurrenceTemplateConflictException(copy.seriesId(), "The series is held. Contact support");
        });
    }

    private static SeriesCopy requireConvertedSeries(String id, List<SeriesCopy> copies, String uid) {
        if (copies.isEmpty()) {
            throw new RecurrenceTemplateNotFoundException(id);
        }
        if (copies.size() > 1) {
            throw new RecurrenceTemplateConflictException(id, "The series is held. Contact support");
        }
        SeriesCopy copy = copies.get(0);
        NewEventData eventData = copy.template().getEventData();
        if (copy.schedule() == null || eventData == null) {
            throw new RecurrenceTemplateConflictException(id, "The series is not converted yet. Refresh in a few minutes");
        }
        EventAuthorizationService.requireMatchingUser(uid, eventData.getOrganiserId(),
                "You are not allowed to update this recurrence series");
        return copy;
    }

    private static Map<String, Object> changedEventDataFields(Map<String, Object> patch, SeriesCopy copy) {
        Map<String, Object> fields = new HashMap<>();
        if (patch == null || patch.isEmpty()) {
            return fields;
        }
        if (patch.containsKey("isPrivate")) {
            boolean isPrivate = requireSeriesPrivacy(patch.get("isPrivate"));
            if (isPrivate != copy.isPrivate()) {
                fields.put("isPrivate", isPrivate);
            }
        }

        if (patch.containsKey("startDate")) {
            throw new IllegalArgumentException("Use startTime to change the series start time");
        }
        Map<String, Object> editable = new HashMap<>(patch);
        editable.keySet().removeAll(Set.of("organiserId", "isActive", "isPrivate"));
        NewEventData requested = seriesEventDataMapper.convertValue(editable, NewEventData.class);
        validateSeriesEventData(requested, editable.keySet(), false);
        // Supplied timestamps are final values, even when they match the stored values.
        if (editable.containsKey("endDate")) {
            fields.put("endDate", requested.getEndDate());
        }
        if (editable.containsKey("registrationDeadline")) {
            fields.put("registrationDeadline", requested.getRegistrationDeadline());
        }
        editable.keySet().removeAll(fields.keySet());
        TypeReference<Map<String, Object>> fieldMap = new TypeReference<>() {};
        Map<String, Object> requestedFields = JavaUtils.objectMapper.convertValue(requested, fieldMap);
        Map<String, Object> storedFields = JavaUtils.objectMapper.convertValue(copy.template().getEventData(), fieldMap);
        Map<?, ?> rawEventData = (Map<?, ?>) copy.data().get("eventData");
        editable.keySet().forEach(key -> {
            if (requestedFields.containsKey(key)
                    && (!rawEventData.containsKey(key) || !Objects.equals(requestedFields.get(key), storedFields.get(key)))) {
                fields.put(key, requestedFields.get(key));
            }
        });
        return fields;
    }

    private static boolean requireSeriesPrivacy(Object value) {
        if (!(value instanceof Boolean isPrivate)) {
            throw new IllegalArgumentException("eventData.isPrivate must be true or false");
        }
        return isPrivate;
    }

    private static void validateSeriesEventData(NewEventData requested, Set<String> fields, boolean creating) {
        if (creating || fields.contains("eventTicketTypes")) {
            Map<String, EventTicketType> ticketTypes = requested.getEventTicketTypes();
            if (ticketTypes == null || ticketTypes.isEmpty()) {
                throw new IllegalArgumentException("eventTicketTypes must contain at least one ticket type");
            }
            ticketTypes.forEach((id, ticket) -> {
                if (id == null || id.isBlank() || !EventTicketTypeService.hasPublicSaleFields(id, ticket)
                        || ticket.getCapacity() == null) {
                    throw new IllegalArgumentException("Each eventTicketTypes entry needs a valid ID, name, price, vacancy and capacity");
                }
                if (ticket.getVacancy() < 0 || ticket.getVacancy() > ticket.getCapacity()) {
                    throw new IllegalArgumentException("Ticket vacancy must be between zero and capacity");
                }
            });
        }
        if ((creating || fields.contains("name")) && (requested.getName() == null || requested.getName().isBlank())) {
            throw new IllegalArgumentException("Event name must not be blank");
        }
        if (fields.contains("maxTicketsPerTransaction") && requested.getMaxTicketsPerTransaction() != null
                && requested.getMaxTicketsPerTransaction() <= 0) {
            throw new IllegalArgumentException("maxTicketsPerTransaction must be positive");
        }
        if (requested.getEventTags() != null && requested.getEventTags().stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("eventTags must not contain null entries");
        }
    }

    @VisibleForTesting
    static RecurrenceSchedule mergeSeriesSchedule(RecurrenceSchedule stored, UpdateRecurrenceSeriesRequest request,
            Instant now, NewEventData baseEvent, Timestamp requestedEnd) {
        var builder = stored.toBuilder().version(stored.getVersion() + 1);
        applySeriesSettings(builder, request.startTime(), request.createDaysBefore(), request.reservedSlots(),
                request.pattern());
        LocalDate today = now.atZone(ZoneId.of(stored.getTimeZone())).toLocalDate();
        Map<String, RecurrenceDate> dates = mergeDates(stored.getDates(), request, today);
        validateScheduledDateLimit(stored.getDates(), dates);

        RecurrenceSchedule schedule = builder.dates(dates).build();
        validateAddedAndRestoredDates(stored, schedule, now, baseEvent, requestedEnd);
        return schedule;
    }

    private static void applySeriesSettings(RecurrenceSchedule.RecurrenceScheduleBuilder builder,
            String startTime, Integer createDaysBefore, List<ReservedSlot> reservedSlots, RecurrencePattern pattern) {
        if (startTime != null) {
            if (!startTime.matches("[0-9]{2}:[0-9]{2}")) {
                throw new IllegalArgumentException("startTime must use HH:mm");
            }
            try {
                LocalTime.parse(startTime);
            } catch (DateTimeParseException e) {
                throw new IllegalArgumentException("startTime must use HH:mm", e);
            }
            builder.startTime(startTime);
        }
        if (createDaysBefore != null) {
            if (createDaysBefore < 0 || createDaysBefore > 365) {
                throw new IllegalArgumentException("createDaysBefore must be from 0 to 365");
            }
            builder.createDaysBefore(createDaysBefore);
        }
        if (reservedSlots != null) {
            for (ReservedSlot slot : reservedSlots) {
                if (slot == null || slot.getName() == null || slot.getName().isBlank()
                        || slot.getEmail() == null || slot.getEmail().isBlank()
                        || slot.getSlots() == null || slot.getSlots() < 1) {
                    throw new IllegalArgumentException("Each reserved slot needs a name, an email and at least one place");
                }
            }
            builder.reservedSlots(reservedSlots);
        }
        if (pattern != null) {
            if (pattern.getStartDate() != null) {
                validateSeriesDate(pattern.getStartDate());
            }
            if (pattern.getEndDate() != null) {
                validateSeriesDate(pattern.getEndDate());
            }
            builder.lastPattern(pattern);
        }
    }

    private static Map<String, RecurrenceDate> mergeDates(Map<String, RecurrenceDate> original,
            UpdateRecurrenceSeriesRequest request, LocalDate today) {
        Set<String> scheduled = seriesDateKeys(request.scheduledDates());
        Set<String> cancel = seriesDateKeys(request.cancelDates());
        Set<String> restore = seriesDateKeys(request.restoreDates());
        if (!Collections.disjoint(cancel, restore)) {
            throw new IllegalArgumentException("A date cannot be cancelled and restored in the same edit");
        }
        if (!original.keySet().containsAll(cancel) || !original.keySet().containsAll(restore)) {
            throw new IllegalArgumentException("Only existing dates can be cancelled or restored");
        }

        Map<String, RecurrenceDate> merged = new HashMap<>(original);
        RecurrenceDate scheduledDate = new RecurrenceDate(RecurrenceDateStatus.SCHEDULED, null);
        for (Map.Entry<String, RecurrenceDate> entry : original.entrySet()) {
            String key = entry.getKey();
            RecurrenceDate date = entry.getValue();
            if (cancel.contains(key)) {
                if (date.getStatus() == RecurrenceDateStatus.CREATED) {
                    throw new IllegalArgumentException("Delete the session to cancel " + key);
                }
                if (date.getStatus() == RecurrenceDateStatus.SCHEDULED) {
                    merged.put(key, new RecurrenceDate(RecurrenceDateStatus.CANCELLED, null));
                }
            } else if (restore.contains(key)) {
                if (date.getStatus() == RecurrenceDateStatus.CREATED || date.getEventId() != null) {
                    throw new IllegalArgumentException("Cannot restore a published or deleted session on " + key);
                }
                if (date.getStatus() == RecurrenceDateStatus.CANCELLED) {
                    merged.put(key, scheduledDate);
                }
            } else if (request.scheduledDates() != null && date.getStatus() == RecurrenceDateStatus.SCHEDULED
                    && !scheduled.contains(key) && !LocalDate.parse(key).isBefore(today)) {
                merged.remove(key);
            }
        }
        for (String key : scheduled) {
            if (!original.containsKey(key)) {
                merged.put(key, scheduledDate);
            }
        }

        return merged;
    }

    private static void validateScheduledDateLimit(Map<String, RecurrenceDate> original,
            Map<String, RecurrenceDate> merged) {
        long count = scheduledCount(merged);
        if (count > 99 && count > scheduledCount(original)) {
            throw new IllegalArgumentException("The edit cannot increase the number of scheduled dates above 99");
        }
    }

    private static long scheduledCount(Map<String, RecurrenceDate> dates) {
        return dates.values().stream().filter(date -> date.getStatus() == RecurrenceDateStatus.SCHEDULED).count();
    }

    private static List<String> addedOrRestoredDates(RecurrenceSchedule stored, RecurrenceSchedule schedule) {
        return schedule.getDates().entrySet().stream()
                .filter(entry -> entry.getValue().getStatus() == RecurrenceDateStatus.SCHEDULED
                        && !entry.getValue().equals(stored.getDates().get(entry.getKey())))
                .map(Map.Entry::getKey).toList();
    }

    private static void validateAddedAndRestoredDates(RecurrenceSchedule stored, RecurrenceSchedule schedule,
            Instant now, NewEventData baseEvent, Timestamp requestedEnd) {
        List<String> dates = addedOrRestoredDates(stored, schedule);
        if (dates.isEmpty()) {
            return;
        }
        Duration duration;
        if (requestedEnd == null) {
            duration = RecurrenceScheduleTimes.sessionDuration(baseEvent.getStartDate(), baseEvent.getEndDate());
        } else {
            LocalDate baseDate = baseEvent.getStartDate().toSqlTimestamp().toInstant()
                    .atZone(ZoneId.of(schedule.getTimeZone())).toLocalDate();
            Instant newStart = RecurrenceScheduleTimes.startInstant(schedule, baseDate);
            duration = RecurrenceScheduleTimes.sessionDuration(RecurrenceScheduleTimes.toTimestamp(newStart), requestedEnd);
        }
        validateNewSeriesDates(schedule, dates, now, duration);
    }

    private static void validateNewSeriesDates(RecurrenceSchedule schedule, Collection<String> dates, Instant now,
            Duration duration) {
        LocalDate today = now.atZone(ZoneId.of(schedule.getTimeZone())).toLocalDate();
        for (String key : dates) {
            LocalDate date = LocalDate.parse(key);
            Instant end = RecurrenceScheduleTimes.endInstant(schedule, date, duration);
            if (date.isBefore(today) || !end.isAfter(now)) {
                throw new IllegalArgumentException("Cannot schedule a past date or a session that has ended: " + key);
            }
        }
    }

    private static Set<String> seriesDateKeys(List<String> dates) {
        Set<String> keys = new HashSet<>();
        if (dates != null) {
            for (String date : dates) {
                validateSeriesDate(date);
                keys.add(date);
            }
        }
        return keys;
    }

    private static void validateSeriesDate(String value) {
        if (value == null || !value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
            throw new IllegalArgumentException("Dates must use YYYY-MM-DD");
        }
        try {
            LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("Invalid date " + value, e);
        }
    }

    public static void deleteRecurrenceTemplate(String recurrenceTemplateId, String organiserId) throws Exception {
        FirebaseService.createFirestoreTransaction(transaction -> {
            List<SeriesCopy> copies = RecurrenceSeriesRepository.readAllCopies(recurrenceTemplateId, transaction);
            if (copies.isEmpty()) {
                throw new RecurrenceTemplateNotFoundException(recurrenceTemplateId);
            }
            if (copies.size() > 1) {
                throw new RecurrenceTemplateConflictException(recurrenceTemplateId, "The series is held. Contact support");
            }
            SeriesCopy copy = copies.get(0);
            NewEventData eventData = copy.template().getEventData();
            EventAuthorizationService.requireMatchingUser(organiserId, eventData == null ? null : eventData.getOrganiserId(),
                    "You are not allowed to delete this recurrence template");
            if (copy.schedule() == null) {
                // Conversion can be pending or held, and the series document does not say which.
                throw new RecurrenceTemplateConflictException(recurrenceTemplateId,
                        "The series is not converted yet. Try again later, or contact support");
            }
            requireUnchangedOldFields(copy);
            // Collections store their own list of series ids.
            List<DocumentReference> collections = EventCollectionsService
                    .getEventCollectionDocumentsContainingRecurringTemplate(recurrenceTemplateId, transaction);
            // Links are stored under the organiser and point at this template by id.
            List<DocumentSnapshot> links = CustomEventLinksService
                    .getEventLinkDocumentsPointedToRecurrence(organiserId, recurrenceTemplateId, transaction);

            transaction.delete(copy.ref());
            // Leave each collection in place and drop this series from its list.
            for (DocumentReference collection : collections) {
                EventCollectionsRepository.removeRecurringTemplateId(collection, recurrenceTemplateId, transaction);
            }
            // Leave each custom link in place and clear the fields that pointed at this series.
            CustomEventLinksService.clearRecurrenceTemplateReference(links, transaction);
            // Take the series off the organiser's private list.
            Users.removeRecurrenceTemplate(organiserId, recurrenceTemplateId, transaction);
            return null;
        });
        logger.info("Deleted recurrence template {}", recurrenceTemplateId);
    }

    private static RecurrenceData calculateRecurrenceDataForCreate(NewRecurrenceData newRecurrenceData, Timestamp startDate) {
        return calculateRecurrenceData(newRecurrenceData, startDate, Map.of(), true);
    }

    private static RecurrenceData calculateRecurrenceData(NewRecurrenceData newRecurrenceData, Timestamp startDate, Map<String, String> pastRecurrences, boolean isCreate) {
        List<Timestamp> allRecurrences = calculateAllRecurrenceDates(startDate, newRecurrenceData.getFrequency(), newRecurrenceData.getRecurrenceAmount(), isCreate);
        return RecurrenceData.builderFromNewRecurrenceData(newRecurrenceData)
                .allRecurrences(allRecurrences)
                .pastRecurrences(pastRecurrences)
                .build();
    }

    @VisibleForTesting
    public static List<Timestamp> calculateAllRecurrenceDates(Timestamp startDate, RecurrenceData.Frequency frequency, Integer recurrenceAmount, boolean isCreate) {
        logger.info("Calculating all recurrence dates from {} with a frequency of {} for {} times", startDate, frequency, recurrenceAmount);
        int starting = isCreate ? 0 : 1;
        switch (frequency) {
            case WEEKLY:
            case FORTNIGHTLY:
                // We want to do recurrenceAmount + 1 as we count the initial date as a recurrence, but not in the UI
                return IntStream.range(starting, recurrenceAmount + 1).mapToObj(recurrenceNumber -> {
                    logger.info("recurrenceNumber {}", recurrenceNumber);
                    LocalDateTime recurrenceDateTime = TimeUtils.convertTimestampToLocalDateTime(startDate)
                            .plusDays((long) recurrenceNumber * frequency.getValue());
                    return TimeUtils.convertLocalDateTimeToTimestamp(recurrenceDateTime);
                }).collect(Collectors.toList());
            case MONTHLY:
                // We want to do recurrenceAmount + 1 as we count the initial date as a recurrence, but not in the UI
                return IntStream.range(starting, recurrenceAmount + 1).mapToObj(recurrenceNumber -> {
                    LocalDateTime recurrenceDateTime = TimeUtils.convertTimestampToLocalDateTime(startDate)
                            .plusMonths(recurrenceNumber);
                    return TimeUtils.convertLocalDateTimeToTimestamp(recurrenceDateTime);
                }).collect(Collectors.toList());
            default:
                return List.of();
        }
    }
}
