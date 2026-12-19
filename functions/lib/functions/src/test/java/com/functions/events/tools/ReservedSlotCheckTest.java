package com.functions.events.tools;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

import com.functions.events.models.EventTicketType;
import com.functions.events.models.NewEventData;
import com.functions.events.models.RecurrenceData;
import com.functions.events.models.RecurrenceTemplate;
import com.functions.events.models.ReservedSlot;
import com.functions.events.tools.ReservedSlotCheck.Problem;

public class ReservedSlotCheckTest {
    private static final ReservedSlot VALID = new ReservedSlot("guest@example.com", "Test guest", 2);

    @Test
    public void ignoresInvalidSlots() {
        assertNull(ReservedSlotCheck.check(series(null, Arrays.asList(null, new ReservedSlot(" ", "Guest", 1),
                new ReservedSlot("guest@example.com", " ", 1), new ReservedSlot("guest@example.com", "Guest", 0)))));
    }

    @Test
    public void reportsAbsentTicketTypesAndVacancy() {
        assertEquals(Problem.NO_TICKET_TYPE, ReservedSlotCheck.check(series(null, List.of(VALID))));
        assertEquals(Problem.NO_TICKET_TYPE, ReservedSlotCheck.check(series(Map.of(), List.of(VALID))));
        assertEquals(Problem.NO_VACANCY, ReservedSlotCheck.check(series(
                Map.of("first", ticketType("First", null)), List.of(VALID))));
    }

    @Test
    public void prefersGeneralAdmissionAndAddsValidSlots() {
        Map<String, EventTicketType> types = new LinkedHashMap<>();
        types.put("first", ticketType("First", 20));
        types.put("general", ticketType("General Admission", 3));
        assertEquals(Problem.EXCEEDS_VACANCY, ReservedSlotCheck.check(series(types, List.of(VALID, VALID))));
        assertNull(ReservedSlotCheck.check(series(types, List.of(VALID))));
        types.remove("general");
        assertNull(ReservedSlotCheck.check(series(types, List.of(VALID, VALID))));
    }

    private static EventTicketType ticketType(String name, Integer vacancy) {
        EventTicketType type = new EventTicketType();
        type.setName(name);
        type.setVacancy(vacancy);
        return type;
    }

    private static RecurrenceTemplate series(Map<String, EventTicketType> types, List<ReservedSlot> slots) {
        NewEventData event = new NewEventData();
        event.setEventTicketTypes(types);
        return RecurrenceTemplate.builder().eventData(event)
                .recurrenceData(RecurrenceData.builder().reservedSlots(slots).build())
                .build();
    }
}
