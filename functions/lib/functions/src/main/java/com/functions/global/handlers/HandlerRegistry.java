package com.functions.global.handlers;

import java.util.HashMap;
import java.util.Map;

import com.functions.attendee.handlers.AddAttendeeHandler;
import com.functions.attendee.handlers.GetEventAttendeeNamesHandler;
import com.functions.attendee.handlers.SetAttendeeTicketsHandler;
import com.functions.events.handlers.CreateEventHandler;
import com.functions.events.handlers.CreateRecurrenceSeriesHandler;
import com.functions.events.handlers.CreateRecurrenceSessionHandler;
import com.functions.events.handlers.DeleteRecurrenceSessionHandler;
import com.functions.events.handlers.DeleteRecurrenceTemplateHandler;
import com.functions.events.handlers.GetEventByIdHandler;
import com.functions.events.handlers.UpdateEventTicketTypeHandler;
import com.functions.events.handlers.GetPartnerEventCollectionHandler;
import com.functions.events.handlers.GetPartnerEventHandler;
import com.functions.events.handlers.GetPartnerEventsHandler;
import com.functions.events.handlers.GetSyrioEventsHandler;
import com.functions.events.handlers.SaveRecurrenceCustomLinkHandler;
import com.functions.events.handlers.UpdateRecurrenceSeriesHandler;
import com.functions.forms.handlers.SaveTempFormResponseHandler;
import com.functions.fulfilment.handlers.CompleteFulfilmentSessionHandler;
import com.functions.fulfilment.handlers.RefreshPyngCheckoutHandler;
import com.functions.fulfilment.handlers.UpdateFulfilmentPurchaserHandler;
import com.functions.fulfilment.handlers.GetFulfilmentEntityInfoHandler;
import com.functions.fulfilment.handlers.GetFulfilmentSessionInfoHandler;
import com.functions.fulfilment.handlers.GetNextFulfilmentEntityHandler;
import com.functions.fulfilment.handlers.GetPrevFulfilmentEntityHandler;
import com.functions.fulfilment.handlers.InitFulfilmentSessionHandler;
import com.functions.fulfilment.handlers.InitPartnerFulfilmentSessionHandler;
import com.functions.fulfilment.handlers.UpdateFulfilmentEntityWithFormResponseIdHandler;
import com.functions.global.models.EndpointType;
import com.functions.global.models.Handler;
import com.functions.tickets.handlers.GetOrderHandler;
import com.functions.tickets.handlers.GetTicketHandler;
import com.functions.tickets.handlers.BookingApprovalHandler;
import com.functions.users.handlers.GetPartnerUserHandler;
import com.functions.users.handlers.ProvisionUserHandler;
import com.functions.pricing.promo.handlers.CreatePromoHandler;
import com.functions.pricing.promo.handlers.DeletePromoHandler;
import com.functions.pricing.handlers.GetPriceQuoteHandler;
import com.functions.pricing.promo.handlers.GetPromosForEventHandler;
import com.functions.pricing.promo.handlers.GetPromosHandler;
import com.functions.pricing.promo.handlers.UpdatePromoHandler;
import com.functions.waitlist.handlers.UpdateFulfilmentEntityWithWaitlistDataHandler;
import com.functions.wrapped.handlers.GetWrappedHandler;

/**
 * Registry for mapping endpoint types to their corresponding handler
 * implementations.
 * This provides centralized handler management and type-safe routing.
 */
public class HandlerRegistry {
    private static final Map<EndpointType, Handler<?, ?>> handlers = new HashMap<>();

    static {
        handlers.put(EndpointType.SAVE_TEMP_FORM_RESPONSE, new SaveTempFormResponseHandler());
        handlers.put(EndpointType.CREATE_EVENT, new CreateEventHandler());
        handlers.put(EndpointType.CREATE_RECURRENCE_TEMPLATE, new CreateRecurrenceSeriesHandler());
        handlers.put(EndpointType.UPDATE_RECURRENCE_TEMPLATE, new UpdateRecurrenceSeriesHandler());
        handlers.put(EndpointType.DELETE_RECURRENCE_TEMPLATE, new DeleteRecurrenceTemplateHandler());
        handlers.put(EndpointType.CREATE_RECURRENCE_SESSION, new CreateRecurrenceSessionHandler());
        handlers.put(EndpointType.DELETE_RECURRENCE_SESSION, new DeleteRecurrenceSessionHandler());
        handlers.put(EndpointType.SAVE_RECURRENCE_CUSTOM_LINK, new SaveRecurrenceCustomLinkHandler());
        handlers.put(EndpointType.INIT_FULFILMENT_SESSION, new InitFulfilmentSessionHandler());
        handlers.put(EndpointType.INIT_PARTNER_FULFILMENT_SESSION, new InitPartnerFulfilmentSessionHandler());
        handlers.put(EndpointType.UPDATE_FULFILMENT_ENTITY_WITH_FORM_RESPONSE_ID,
                new UpdateFulfilmentEntityWithFormResponseIdHandler());
        handlers.put(EndpointType.GET_PREV_FULFILMENT_ENTITY, new GetPrevFulfilmentEntityHandler());
        handlers.put(EndpointType.GET_NEXT_FULFILMENT_ENTITY, new GetNextFulfilmentEntityHandler());
        handlers.put(EndpointType.GET_FULFILMENT_SESSION_INFO, new GetFulfilmentSessionInfoHandler());
        handlers.put(EndpointType.GET_FULFILMENT_ENTITY_INFO, new GetFulfilmentEntityInfoHandler());
        handlers.put(EndpointType.COMPLETE_FULFILMENT_SESSION, new CompleteFulfilmentSessionHandler());
        handlers.put(EndpointType.UPDATE_FULFILMENT_PURCHASER, new UpdateFulfilmentPurchaserHandler());
        handlers.put(EndpointType.REFRESH_PYNG_CHECKOUT, new RefreshPyngCheckoutHandler());
        // Same handler, two auth levels: it branches on AuthContext.level().
        GetWrappedHandler getWrappedHandler = new GetWrappedHandler();
        handlers.put(EndpointType.GET_SPORTSHUB_WRAPPED, getWrappedHandler);
        handlers.put(EndpointType.GET_SPORTSHUB_WRAPPED_BY_SHARE_ID, getWrappedHandler);
        handlers.put(EndpointType.UPDATE_FULFILMENT_ENTITY_WITH_WAITLIST_DATA,
                new UpdateFulfilmentEntityWithWaitlistDataHandler());
        handlers.put(EndpointType.GET_SYRIO_EVENTS, new GetSyrioEventsHandler());
        handlers.put(EndpointType.GET_PARTNER_EVENTS, new GetPartnerEventsHandler());
        handlers.put(EndpointType.GET_PARTNER_EVENT, new GetPartnerEventHandler());
        handlers.put(EndpointType.GET_PARTNER_EVENT_COLLECTION, new GetPartnerEventCollectionHandler());
        handlers.put(EndpointType.GET_PARTNER_USER, new GetPartnerUserHandler());
        handlers.put(EndpointType.UPDATE_EVENT_TICKET_TYPE, new UpdateEventTicketTypeHandler());
        handlers.put(EndpointType.GET_EVENT_BY_ID, new GetEventByIdHandler());
        handlers.put(EndpointType.GET_ORDER, new GetOrderHandler());
        handlers.put(EndpointType.GET_TICKET, new GetTicketHandler());
        handlers.put(EndpointType.ADD_ATTENDEE, new AddAttendeeHandler());
        handlers.put(EndpointType.SET_ATTENDEE_TICKETS, new SetAttendeeTicketsHandler());
        handlers.put(EndpointType.GET_EVENT_ATTENDEE_NAMES, new GetEventAttendeeNamesHandler());
        handlers.put(EndpointType.BOOKING_APPROVAL, new BookingApprovalHandler());
        handlers.put(EndpointType.PROVISION_USER, new ProvisionUserHandler());
        handlers.put(EndpointType.CREATE_PROMO, new CreatePromoHandler());
        handlers.put(EndpointType.UPDATE_PROMO, new UpdatePromoHandler());
        handlers.put(EndpointType.DELETE_PROMO, new DeletePromoHandler());
        handlers.put(EndpointType.GET_PROMOS, new GetPromosHandler());
        handlers.put(EndpointType.GET_PROMOS_FOR_EVENT, new GetPromosForEventHandler());
        handlers.put(EndpointType.GET_PRICE_QUOTE, new GetPriceQuoteHandler());
    }

    /**
     * Get the handler implementation for a given endpoint type.
     *
     * @param endpointType the endpoint type
     * @return the handler implementation
     * @throws IllegalArgumentException if no handler is registered for the endpoint
     *                                  type
     */
    @SuppressWarnings("unchecked")
    public static <S, T> Handler<S, T> getHandler(EndpointType endpointType) {
        Handler<?, ?> handler = handlers.get(endpointType);
        if (handler == null) {
            throw new IllegalArgumentException("No handler registered for endpoint type: " + endpointType);
        }
        // This cast is safe because the handlers map is populated in a type-safe manner
        return (Handler<S, T>) handler;
    }

    /**
     * Check if a handler is registered for the given endpoint type.
     *
     * @param endpointType the endpoint type
     * @return true if a handler is registered, false otherwise
     */
    public static boolean hasHandler(EndpointType endpointType) {
        return handlers.containsKey(endpointType);
    }
}
