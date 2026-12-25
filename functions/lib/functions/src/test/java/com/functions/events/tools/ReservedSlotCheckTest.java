package com.functions.events.tools;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.functions.events.models.EventTicketType;
import com.functions.events.models.NewEventData;
import com.functions.events.models.RecurrenceData;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.RecurrenceTemplate;
import com.functions.events.models.ReservedSlot;
import com.functions.events.tools.RecurrenceSnapshotLoader.Loaded;
import com.functions.events.verification.RecurrenceSnapshot;
import com.functions.events.verification.RecurrenceSnapshot.SeriesCopy;
import com.functions.events.verification.RecurrenceSnapshot.StoragePath;

public class ReservedSlotCheckTest {
    private static final ReservedSlot VALID = new ReservedSlot("guest@example.com", "Test guest", 2);

    @Rule
    public final TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void ignoresInvalidSlots() throws IOException {
        assertNull(reportedProblem(Map.of("first", ticketType("first", "First", 2)),
                Arrays.asList(null, new ReservedSlot(" ", "Guest", 1),
                new ReservedSlot("guest@example.com", " ", 1), new ReservedSlot("guest@example.com", "Guest", 0))));
    }

    @Test
    public void reportsAbsentTicketTypesAndVacancy() throws IOException {
        assertEquals("NO_TICKET_TYPE", reportedProblem(null, List.of(VALID)));
        assertEquals("NO_TICKET_TYPE", reportedProblem(Map.of(), List.of(VALID)));
        assertNull(reportedProblem(Map.of(), List.of(new ReservedSlot(" ", "Guest", 1))));
        assertEquals("NO_VACANCY", reportedProblem(Map.of("first", ticketType("first", "First", null)), List.of(VALID)));
    }

    @Test
    public void prefersGeneralAdmissionAndAddsValidSlots() throws IOException {
        Map<String, EventTicketType> types = new LinkedHashMap<>();
        types.put("first", ticketType("first", "First", 20));
        types.put("general", ticketType("general", "General Admission", 3));
        assertEquals("EXCEEDS_VACANCY", reportedProblem(types, List.of(VALID, VALID)));
        assertNull(reportedProblem(types, List.of(VALID)));
        types.remove("general");
        assertNull(reportedProblem(types, List.of(VALID, VALID)));
    }

    @Test
    public void reportsAmbiguousReservationTicketTypes() throws IOException {
        assertEquals("AMBIGUOUS_TICKET_TYPE", reportedProblem(
                Map.of("a", ticketType("a", "First", 5), "b", ticketType("b", "Second", 5)), List.of(VALID)));
        assertEquals("AMBIGUOUS_TICKET_TYPE", reportedProblem(Map.of(
                "a", ticketType("a", "General Admission", 5), "b", ticketType("b", "General Admission", 5)), List.of(VALID)));
    }

    @Test
    public void reportsInvalidReservationTicketIds() throws IOException {
        var types = Map.of("ga", ticketType("vip", "General Admission", 5), "vip", ticketType("vip", "VIP", 5));
        assertEquals("INVALID_TICKET_TYPE_ID", reportedProblem(types, List.of(VALID)));
        assertEquals("INVALID_TICKET_TYPE_ID", reportedProblem(
                Map.of("a", ticketType(null, "First", 5)), List.of(VALID)));
        assertEquals("INVALID_TICKET_TYPE_ID", reportedProblem(
                Map.of("a.b", ticketType("a.b", "First", 5)), List.of(VALID)));
    }

    @Test
    public void reportsInvalidCapacityForTheSelectedTicket() throws IOException {
        EventTicketType ticket = ticketType("b", "General Admission", 5);
        Map<String, EventTicketType> types = Map.of("a", ticketType("a", "First", 10), "b", ticket);
        ticket.setCapacity(null);
        assertEquals("INVALID_CAPACITY", reportedProblem(types, List.of(VALID)));
        ticket.setCapacity(4);
        assertEquals("INVALID_CAPACITY", reportedProblem(types, List.of(VALID)));
    }

    @Test
    public void usesScheduleReservationsForConvertedSeries() throws IOException {
        var types = Map.of("a", ticketType("a", "First", 1));
        var schedule = RecurrenceSchedule.builder().reservedSlots(List.of(VALID)).build();
        assertEquals("EXCEEDS_VACANCY", reportedProblem(types, List.of(), schedule));
        assertNull(reportedProblem(types, List.of(VALID), schedule.toBuilder().reservedSlots(List.of()).build()));
    }

    private static EventTicketType ticketType(String id, String name, Integer vacancy) {
        EventTicketType type = new EventTicketType();
        type.setId(id);
        type.setName(name);
        type.setVacancy(vacancy);
        type.setCapacity(vacancy);
        return type;
    }

    private String reportedProblem(Map<String, EventTicketType> types, List<ReservedSlot> slots) throws IOException {
        return reportedProblem(types, slots, null);
    }

    private String reportedProblem(Map<String, EventTicketType> types, List<ReservedSlot> slots,
            RecurrenceSchedule schedule) throws IOException {
        NewEventData event = new NewEventData();
        event.setEventTicketTypes(types);
        RecurrenceTemplate template = RecurrenceTemplate.builder().eventData(event)
                .recurrenceData(RecurrenceData.builder().reservedSlots(slots).build())
                .build();
        var copy = new SeriesCopy(StoragePath.ACTIVE_PUBLIC, template, schedule);
        var snapshot = new RecurrenceSnapshot(Map.of("series", List.of(copy)), Map.of(), Set.of(), Set.of(), List.of());
        Path dir = temp.newFolder().toPath();
        try (PrintStream stdout = new PrintStream(new ByteArrayOutputStream())) {
            RecurringDryRun.writeReport("demo-report", dir, Instant.parse("2026-12-19T00:00:00Z"),
                    LocalDate.parse("2026-12-19"), new Loaded(snapshot, Map.of()), stdout);
        }
        return new ObjectMapper().readTree(dir.resolve("series.json").toFile())
                .at("/series/reservedSlotProblem").asText(null);
    }
}
