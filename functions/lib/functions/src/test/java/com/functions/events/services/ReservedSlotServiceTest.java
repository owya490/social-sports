package com.functions.events.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

import com.functions.events.models.EventTicketType;
import com.functions.events.models.NewEventData;
import com.functions.events.models.ReservedSlot;
import com.functions.events.services.ReservedSlotService.NewEventBooking;

public class ReservedSlotServiceTest {
    @Test
    public void bookingOnANewEventTakesGeneralAdmissionVacancyInMemory() {
        NewEventData event = event(10, 5);

        NewEventBooking booking = ReservedSlotService.bookReservedSlotsOnNewEvent(event, Arrays.asList(
                new ReservedSlot(" Alice@Example.com ", " Alice ", 2),
                new ReservedSlot("", "No Email", 1),
                new ReservedSlot("bob@example.com", "", 1),
                new ReservedSlot("carol@example.com", "Carol", 0),
                null));

        assertEquals("ga", booking.ticketType().getId());
        assertEquals(Integer.valueOf(10), booking.ticketType().getVacancy());
        assertEquals(List.of(new ReservedSlot(" Alice@Example.com ", " Alice ", 2)), booking.slots());
        assertEquals(2, booking.ticketCount());
        assertEquals(Integer.valueOf(8), event.getEventTicketTypes().get("ga").getVacancy());
        assertEquals(Integer.valueOf(5), event.getEventTicketTypes().get("vip").getVacancy());
        // Today's reserved slots leave the top-level vacancy alone.
        assertEquals(Integer.valueOf(10), event.getVacancy());
    }

    @Test
    public void bookingOnANewEventIsCappedToVacancyInOrder() {
        NewEventData event = event(3, 5);

        NewEventBooking booking = ReservedSlotService.bookReservedSlotsOnNewEvent(event, List.of(
                new ReservedSlot("a@example.com", "A", 2),
                new ReservedSlot("b@example.com", "B", 2),
                new ReservedSlot("c@example.com", "C", 1)));

        assertEquals(List.of(new ReservedSlot("a@example.com", "A", 2), new ReservedSlot("b@example.com", "B", 1)),
                booking.slots());
        assertEquals(Integer.valueOf(0), event.getEventTicketTypes().get("ga").getVacancy());
    }

    @Test
    public void bookingOnANewEventCapsSlotsWhoseTotalExceedsTheIntegerRange() {
        NewEventData event = event(2, 5);

        NewEventBooking booking = ReservedSlotService.bookReservedSlotsOnNewEvent(event, List.of(
                new ReservedSlot("a@example.com", "A", Integer.MAX_VALUE),
                new ReservedSlot("b@example.com", "B", 1)));

        assertEquals(2, booking.ticketCount());
        assertEquals(List.of(new ReservedSlot("a@example.com", "A", 2)), booking.slots());
        assertEquals(Integer.valueOf(0), event.getEventTicketTypes().get("ga").getVacancy());
    }

    @Test
    public void bookingWithoutValidSlotsChangesNothing() {
        NewEventData event = event(10, 5);
        event.setEventTicketTypes(null);

        NewEventBooking booking = ReservedSlotService.bookReservedSlotsOnNewEvent(event,
                List.of(new ReservedSlot("a@example.com", "A", 0)));

        assertTrue(booking.slots().isEmpty());
        assertEquals(0, booking.ticketCount());
    }

    @Test(expected = IllegalStateException.class)
    public void bookingFailsWithoutTicketTypes() {
        NewEventData event = event(10, 5);
        event.setEventTicketTypes(null);

        ReservedSlotService.bookReservedSlotsOnNewEvent(event, List.of(new ReservedSlot("a@example.com", "A", 1)));
    }

    @Test(expected = IllegalStateException.class)
    public void bookingFailsWithoutVacancy() {
        NewEventData event = event(10, 5);
        event.getEventTicketTypes().get("ga").setVacancy(null);

        ReservedSlotService.bookReservedSlotsOnNewEvent(event, List.of(new ReservedSlot("a@example.com", "A", 1)));
    }

    private static NewEventData event(int gaVacancy, int vipVacancy) {
        NewEventData event = new NewEventData();
        event.setVacancy(10);
        Map<String, EventTicketType> ticketTypes = new HashMap<>();
        ticketTypes.put("ga", ticketType("ga", "General Admission", gaVacancy));
        ticketTypes.put("vip", ticketType("vip", "VIP", vipVacancy));
        event.setEventTicketTypes(ticketTypes);
        return event;
    }

    private static EventTicketType ticketType(String id, String name, int vacancy) {
        EventTicketType type = new EventTicketType();
        type.setId(id);
        type.setName(name);
        type.setPrice(1000);
        type.setCapacity(20);
        type.setVacancy(vacancy);
        return type;
    }
}
