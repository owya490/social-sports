package com.functions.events.tools;

import java.util.List;
import java.util.Map;

import javax.annotation.Nullable;

import com.functions.events.models.EventTicketType;
import com.functions.events.models.RecurrenceTemplate;
import com.functions.events.models.ReservedSlot;
import com.functions.events.services.EventTicketTypeService;

final class ReservedSlotCheck {
    enum Problem {
        NO_TICKET_TYPE,
        NO_VACANCY,
        EXCEEDS_VACANCY
    }

    private ReservedSlotCheck() {
    }

    @Nullable
    static Problem check(RecurrenceTemplate template) {
        List<ReservedSlot> slots = template.getRecurrenceData() == null
                ? null : template.getRecurrenceData().getReservedSlots();
        if (slots == null) {
            return null;
        }
        long total = slots.stream()
                .filter(slot -> slot != null && slot.getSlots() != null && slot.getSlots() > 0)
                .filter(slot -> slot.getEmail() != null && !slot.getEmail().trim().isEmpty())
                .filter(slot -> slot.getName() != null && !slot.getName().trim().isEmpty())
                .mapToLong(ReservedSlot::getSlots)
                .sum();
        if (total == 0) {
            return null;
        }

        Map<String, EventTicketType> ticketTypes = template.getEventData() == null
                ? null : template.getEventData().getEventTicketTypes();
        if (ticketTypes == null || ticketTypes.isEmpty()) {
            return Problem.NO_TICKET_TYPE;
        }
        EventTicketType ticketType = ticketTypes.values().stream()
                .filter(type -> type != null
                        && EventTicketTypeService.GENERAL_TICKET_TYPE_NAME.equals(type.getName()))
                .findFirst().orElseGet(() -> ticketTypes.values().iterator().next());
        if (ticketType == null) {
            return Problem.NO_TICKET_TYPE;
        }
        Integer vacancy = ticketType.getVacancy();
        if (vacancy == null) {
            return Problem.NO_VACANCY;
        }
        return total > vacancy ? Problem.EXCEEDS_VACANCY : null;
    }
}
