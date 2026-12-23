package com.functions.events.handlers;

import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.functions.events.models.EventData;
import com.functions.events.models.EventTicketType;
import com.functions.events.models.requests.UpdateEventTicketTypeRequest;
import com.functions.events.repositories.EventsRepository;
import com.functions.events.services.EventTicketTypeService;
import com.functions.firebase.services.FirebaseService;
import com.functions.global.models.AuthContext;
import com.functions.global.models.Handler;
import com.functions.global.models.requests.UnifiedRequest;
import com.functions.global.services.EventAuthorizationService;
import com.functions.utils.JavaUtils;

public class UpdateEventTicketTypeHandler
        implements Handler<UpdateEventTicketTypeRequest, Map<String, EventTicketType>> {

    private static final Logger logger = LoggerFactory.getLogger(UpdateEventTicketTypeHandler.class);

    @Override
    public UpdateEventTicketTypeRequest parse(UnifiedRequest request) {
        return JavaUtils.objectMapper.convertValue(request.data(), UpdateEventTicketTypeRequest.class);
    }

    @Override
    public Map<String, EventTicketType> handle(UpdateEventTicketTypeRequest request, AuthContext auth) throws Exception {
        try {
            String uid = auth.requireUid();
            var saved = FirebaseService.createFirestoreTransaction(transaction -> {
                var snapshot = EventsRepository.getEventSnapshot(request.eventId(), transaction);
                EventAuthorizationService.requireMatchingUser(uid, snapshot.getString("organiserId"),
                        "You are not allowed to manage this event");

                EventData event = snapshot.toObject(EventData.class);
                var updates = EventTicketTypeService.editTicketType(event, request);
                EventsRepository.updateEventByReference(snapshot.getReference(), updates, transaction);
                return event.getEventTicketTypes();
            });
            logger.info("Ticket change succeeded eventId={} ticketTypeId={} action={}",
                    request.eventId(), request.ticketTypeId(), request.action());
            return saved;
        } catch (Exception e) {
            logger.warn("Ticket change failed eventId={} ticketTypeId={} action={} error={}",
                    request.eventId(), request.ticketTypeId(), request.action(), e.getClass().getSimpleName());
            throw e;
        }
    }
}
