package com.functions.events.services;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.functions.events.exceptions.RecurrenceTemplateConflictException;
import com.functions.events.exceptions.RecurrenceTemplateNotFoundException;
import com.functions.events.models.EventTicketType;
import com.functions.events.models.NewEventData;
import com.functions.events.models.NewRecurrenceData;
import com.functions.events.models.RecurrenceData;
import com.functions.events.models.RecurrenceDate;
import com.functions.events.models.RecurrenceDateStatus;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.RecurrenceTemplate;
import com.functions.events.models.ReservedSlot;
import com.functions.events.models.requests.UpdateRecurrenceSeriesRequest;
import com.functions.events.repositories.EventCollectionsRepository;
import com.functions.events.repositories.RecurrenceSeriesRepository;
import com.functions.events.repositories.RecurrenceSeriesRepository.SeriesCopy;
import com.functions.events.repositories.RecurrenceSeriesRepository.SeriesWrite;
import com.functions.events.repositories.RecurrenceTemplateRepository;
import com.functions.events.utils.RecurrenceScheduleTimes;
import com.functions.firebase.services.FirebaseService;
import com.functions.global.exceptions.AuthorizationException;
import com.functions.global.services.EventAuthorizationService;
import com.functions.users.models.PrivateUserData;
import com.functions.users.services.Users;
import com.functions.utils.JavaUtils;
import com.functions.utils.TimeUtils;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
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
import java.time.format.DateTimeParseException;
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
    private static final ObjectMapper seriesEditEventDataMapper = JavaUtils.objectMapper.copy()
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT);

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

    public static void updateRecurrenceSeries(UpdateRecurrenceSeriesRequest request, String uid, Clock clock)
            throws Exception {
        String id = request.recurrenceTemplateId();
        if (request.version() == null) {
            throw new RecurrenceTemplateConflictException(id, "Refresh the page before editing this series");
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
            RecurrenceScheduleConversion.oldFieldsChanged(copy.template(), stored).ifPresent(detail -> {
                logger.error("Recurrence series {} is held: OLD_FIELDS_CHANGED: {}", id, detail);
                throw new RecurrenceTemplateConflictException(id, "The series is held. Contact support");
            });

            Map<String, Object> eventDataFields = changedEventDataFields(patch, copy);
            Boolean newPrivacy = (Boolean) eventDataFields.remove("isPrivate");
            boolean isPrivate = newPrivacy == null ? copy.isPrivate() : newPrivacy;
            RecurrenceSchedule schedule = mergeSeriesSchedule(stored, request, now, storedEventData,
                    (Timestamp) eventDataFields.get("endDate"));
            boolean addsOrRestoresDates = !addedOrRestoredDates(stored, schedule).isEmpty();
            // Unrelated edits must still work on legacy series with incomplete inventory.
            Object changedTickets = eventDataFields.get("eventTicketTypes");
            if (addsOrRestoresDates || request.reservedSlots() != null || changedTickets != null) {
                Map<String, EventTicketType> tickets = changedTickets != null
                        ? seriesEditEventDataMapper.convertValue(changedTickets, new TypeReference<>() {})
                        : storedEventData.getEventTicketTypes();
                ReservedSlotService.validateReservedCapacity(schedule.getReservedSlots(), tickets);
            }
            boolean reactivate = !copy.isActive() && addsOrRestoresDates;
            RecurrenceData storedRecurrenceData = copy.template().getRecurrenceData();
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
            if (!(patch.get("isPrivate") instanceof Boolean isPrivate)) {
                throw new IllegalArgumentException("eventData.isPrivate must be true or false");
            }
            if (isPrivate != copy.isPrivate()) {
                fields.put("isPrivate", isPrivate);
            }
        }

        if (patch.containsKey("startDate")) {
            throw new IllegalArgumentException("Use startTime to change the series start time");
        }
        Map<String, Object> editable = new HashMap<>(patch);
        editable.keySet().removeAll(Set.of("organiserId", "isActive", "isPrivate"));
        NewEventData requested = seriesEditEventDataMapper.convertValue(editable, NewEventData.class);
        if (editable.containsKey("eventTicketTypes")) {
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
        if (editable.containsKey("name") && (requested.getName() == null || requested.getName().isBlank())) {
            throw new IllegalArgumentException("Event name must not be blank");
        }
        if (editable.containsKey("maxTicketsPerTransaction") && requested.getMaxTicketsPerTransaction() != null
                && requested.getMaxTicketsPerTransaction() <= 0) {
            throw new IllegalArgumentException("maxTicketsPerTransaction must be positive");
        }
        if (requested.getEventTags() != null && requested.getEventTags().stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("eventTags must not contain null entries");
        }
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

    @VisibleForTesting
    static RecurrenceSchedule mergeSeriesSchedule(RecurrenceSchedule stored, UpdateRecurrenceSeriesRequest request,
            Instant now, NewEventData baseEvent, Timestamp requestedEnd) {
        var builder = stored.toBuilder().version(stored.getVersion() + 1);
        applySeriesSettings(builder, request);
        LocalDate today = now.atZone(ZoneId.of(stored.getTimeZone())).toLocalDate();
        Map<String, RecurrenceDate> dates = mergeDates(stored.getDates(), request, today);
        validateScheduledDateLimit(stored.getDates(), dates);

        RecurrenceSchedule schedule = builder.dates(dates).build();
        validateAddedAndRestoredDates(stored, schedule, today, now, baseEvent, requestedEnd);
        return schedule;
    }

    private static void applySeriesSettings(RecurrenceSchedule.RecurrenceScheduleBuilder builder,
            UpdateRecurrenceSeriesRequest request) {
        if (request.startTime() != null) {
            if (!request.startTime().matches("[0-9]{2}:[0-9]{2}")) {
                throw new IllegalArgumentException("startTime must use HH:mm");
            }
            try {
                LocalTime.parse(request.startTime());
            } catch (DateTimeParseException e) {
                throw new IllegalArgumentException("startTime must use HH:mm", e);
            }
            builder.startTime(request.startTime());
        }
        if (request.createDaysBefore() != null) {
            if (request.createDaysBefore() < 0 || request.createDaysBefore() > 365) {
                throw new IllegalArgumentException("createDaysBefore must be from 0 to 365");
            }
            builder.createDaysBefore(request.createDaysBefore());
        }
        if (request.reservedSlots() != null) {
            for (ReservedSlot slot : request.reservedSlots()) {
                if (slot == null || slot.getName() == null || slot.getName().isBlank()
                        || slot.getEmail() == null || slot.getEmail().isBlank()
                        || slot.getSlots() == null || slot.getSlots() < 1) {
                    throw new IllegalArgumentException("Each reserved slot needs a name, an email and at least one place");
                }
            }
            builder.reservedSlots(request.reservedSlots());
        }
        if (request.pattern() != null) {
            if (request.pattern().getStartDate() != null) {
                validateEditDate(request.pattern().getStartDate());
            }
            if (request.pattern().getEndDate() != null) {
                validateEditDate(request.pattern().getEndDate());
            }
            builder.lastPattern(request.pattern());
        }
    }

    private static Map<String, RecurrenceDate> mergeDates(Map<String, RecurrenceDate> original,
            UpdateRecurrenceSeriesRequest request, LocalDate today) {
        Set<String> scheduled = editDates(request.scheduledDates());
        Set<String> cancel = editDates(request.cancelDates());
        Set<String> restore = editDates(request.restoreDates());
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
            LocalDate today, Instant now, NewEventData baseEvent, Timestamp requestedEnd) {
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
        for (String key : dates) {
            LocalDate date = LocalDate.parse(key);
            Instant end = RecurrenceScheduleTimes.endInstant(schedule, date, duration);
            if (date.isBefore(today) || !end.isAfter(now)) {
                throw new IllegalArgumentException("Cannot schedule a past date or a session that has ended: " + key);
            }
        }
    }

    private static Set<String> editDates(List<String> dates) {
        Set<String> keys = new HashSet<>();
        if (dates != null) {
            for (String date : dates) {
                validateEditDate(date);
                keys.add(date);
            }
        }
        return keys;
    }

    private static void validateEditDate(String value) {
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
            // Reads first. A retried transaction must not write before these queries finish.
            // The same template id can exist in more than one active/private location.
            List<DocumentReference> templateRefs = RecurrenceTemplateRepository
                    .findRecurrenceTemplateRefs(recurrenceTemplateId, transaction);
            if (templateRefs.isEmpty()) {
                throw new RecurrenceTemplateNotFoundException(recurrenceTemplateId);
            }
            // Collections store their own list of series ids.
            List<DocumentReference> collections = EventCollectionsService
                    .getEventCollectionDocumentsContainingRecurringTemplate(recurrenceTemplateId, transaction);
            // Links are stored under the organiser and point at this template by id.
            List<DocumentSnapshot> links = CustomEventLinksService
                    .getEventLinkDocumentsPointedToRecurrence(organiserId, recurrenceTemplateId, transaction);

            // Delete every copy of the template.
            for (DocumentReference templateRef : templateRefs) {
                transaction.delete(templateRef);
            }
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
