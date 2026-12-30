package com.functions.global.models;

import java.util.Map;

import com.functions.attendee.models.requests.AddAttendeeRequest;
import com.functions.attendee.models.requests.GetEventAttendeeNamesRequest;
import com.functions.attendee.models.requests.SetAttendeeTicketsRequest;
import com.functions.attendee.models.responses.AddAttendeeResponse;
import com.functions.attendee.models.responses.GetEventAttendeeNamesResponse;
import com.functions.attendee.models.responses.SetAttendeeTicketsResponse;
import com.functions.events.models.CustomEventLink;
import com.functions.events.models.NewEventData;
import com.functions.events.models.requests.GetEventByIdRequest;
import com.functions.events.models.responses.DeleteRecurrenceSessionResponse;
import com.functions.events.models.requests.UpdateEventTicketTypeRequest;
import com.functions.events.models.requests.GetPartnerEventCollectionRequest;
import com.functions.events.models.requests.GetPartnerEventRequest;
import com.functions.events.models.requests.GetPartnerEventsRequest;
import com.functions.events.models.requests.GetSyrioEventsRequest;
import com.functions.events.models.requests.CreateRecurrenceSeriesRequest;
import com.functions.events.models.requests.CreateRecurrenceSessionRequest;
import com.functions.events.models.requests.DeleteRecurrenceTemplateRequest;
import com.functions.events.models.requests.UpdateRecurrenceSeriesRequest;
import com.functions.events.models.responses.CreateRecurrenceSeriesResponse;
import com.functions.events.models.responses.CreateRecurrenceSessionResponse;
import com.functions.events.models.responses.DeleteRecurrenceTemplateResponse;
import com.functions.events.models.responses.GetEventByIdResponse;
import com.functions.events.models.responses.GetPartnerEventCollectionResponse;
import com.functions.events.models.responses.GetPartnerEventResponse;
import com.functions.events.models.responses.GetPartnerEventsResponse;
import com.functions.events.models.responses.GetSyrioEventsResponse;
import com.functions.events.models.responses.CreateEventResponse;
import com.functions.events.models.responses.UpdateRecurrenceSeriesResponse;
import com.functions.forms.models.requests.SaveTempFormResponseRequest;
import com.functions.forms.models.responses.SaveTempFormResponseResponse;
import com.functions.fulfilment.models.requests.CompleteFulfilmentSessionRequest;
import com.functions.fulfilment.models.requests.GetFulfilmentEntityInfoRequest;
import com.functions.fulfilment.models.requests.RefreshPyngCheckoutRequest;
import com.functions.fulfilment.models.requests.UpdateFulfilmentPurchaserRequest;
import com.functions.fulfilment.models.requests.GetFulfilmentSessionInfoRequest;
import com.functions.fulfilment.models.requests.GetNextFulfilmentEntityRequest;
import com.functions.fulfilment.models.requests.GetPrevFulfilmentEntityRequest;
import com.functions.fulfilment.models.requests.InitCheckoutFulfilmentSessionRequest;
import com.functions.fulfilment.models.requests.InitPartnerFulfilmentSessionRequest;
import com.functions.fulfilment.models.requests.UpdateFulfilmentEntityWithFormResponseIdRequest;
import com.functions.fulfilment.models.responses.GetFulfilmentEntityInfoResponse;
import com.functions.fulfilment.models.responses.RefreshPyngCheckoutResponse;
import com.functions.fulfilment.models.responses.UpdateFulfilmentPurchaserResponse;
import com.functions.fulfilment.models.responses.GetFulfilmentSessionInfoResponse;
import com.functions.fulfilment.models.responses.GetNextFulfilmentEntityResponse;
import com.functions.fulfilment.models.responses.GetPrevFulfilmentEntityResponse;
import com.functions.fulfilment.models.responses.InitCheckoutFulfilmentSessionResponse;
import com.functions.fulfilment.models.responses.InitPartnerFulfilmentSessionResponse;
import com.functions.tickets.models.Ticket;
import com.functions.tickets.models.requests.BookingApprovalRequest;
import com.functions.tickets.models.requests.get.GetOrderRequest;
import com.functions.tickets.models.requests.get.GetTicketRequest;
import com.functions.tickets.models.responses.BookingApprovalResponse;
import com.functions.tickets.models.responses.get.GetOrderResponse;
import com.functions.waitlist.models.requests.UpdateFulfilmentEntityWithWaitlistDataRequest;
import com.functions.waitlist.models.responses.UpdateFulfilmentEntityWithWaitlistDataResponse;
import com.functions.users.models.requests.GetPartnerUserRequest;
import com.functions.users.models.requests.ProvisionUserRequest;
import com.functions.users.models.responses.GetPartnerUserResponse;
import com.functions.users.models.responses.ProvisionUserResponse;
import com.functions.pricing.models.PriceQuote;
import com.functions.pricing.promo.models.PromoRecord;
import com.functions.pricing.promo.models.requests.CreatePromoRequest;
import com.functions.pricing.promo.models.requests.DeletePromoRequest;
import com.functions.pricing.models.requests.GetPriceQuoteRequest;
import com.functions.pricing.promo.models.requests.GetPromosForEventRequest;
import com.functions.pricing.promo.models.requests.GetPromosRequest;
import com.functions.pricing.promo.models.requests.UpdatePromoRequest;
import com.functions.pricing.promo.models.responses.DeletePromoResponse;
import com.functions.pricing.promo.models.responses.GetPromosForEventResponse;
import com.functions.pricing.promo.models.responses.GetPromosResponse;
import com.functions.wrapped.models.requests.GetWrappedRequest;
import com.functions.wrapped.models.responses.GetWrappedResponse;

import lombok.Getter;

/**
 * Enum defining all available endpoint types with their corresponding request
 * and response classes.
 * This enables type-safe routing and deserialization in the
 * GlobalAppController.
 */
@Getter
public enum EndpointType {
    // The guest checkout flow (this constant and the fulfilment group below) is
    // PUBLIC so that buying a ticket does not require a Firebase account.
    // TODO: introduce a per-session SESSION tier for that group as a follow-up, so a
    // fulfilment session can only be advanced by the guest who owns it.
    SAVE_TEMP_FORM_RESPONSE(SaveTempFormResponseRequest.class, SaveTempFormResponseResponse.class, AuthLevel.PUBLIC),
    UPDATE_EVENT_TICKET_TYPE(UpdateEventTicketTypeRequest.class, Map.class, AuthLevel.AUTHENTICATED),
    CREATE_EVENT(NewEventData.class, CreateEventResponse.class, AuthLevel.AUTHENTICATED),
    CREATE_RECURRENCE_TEMPLATE(CreateRecurrenceSeriesRequest.class, CreateRecurrenceSeriesResponse.class,
            AuthLevel.AUTHENTICATED),
    UPDATE_RECURRENCE_TEMPLATE(UpdateRecurrenceSeriesRequest.class, UpdateRecurrenceSeriesResponse.class,
            AuthLevel.AUTHENTICATED),
    DELETE_RECURRENCE_TEMPLATE(DeleteRecurrenceTemplateRequest.class, DeleteRecurrenceTemplateResponse.class,
            AuthLevel.AUTHENTICATED),
    CREATE_RECURRENCE_SESSION(CreateRecurrenceSessionRequest.class, CreateRecurrenceSessionResponse.class,
            AuthLevel.AUTHENTICATED),
    DELETE_RECURRENCE_SESSION(GetEventByIdRequest.class, DeleteRecurrenceSessionResponse.class, AuthLevel.AUTHENTICATED),
    SAVE_RECURRENCE_CUSTOM_LINK(CustomEventLink.class, CustomEventLink.class, AuthLevel.AUTHENTICATED),
    INIT_FULFILMENT_SESSION(InitCheckoutFulfilmentSessionRequest.class, InitCheckoutFulfilmentSessionResponse.class,
            AuthLevel.PUBLIC),
    INIT_PARTNER_FULFILMENT_SESSION(InitPartnerFulfilmentSessionRequest.class,
            InitPartnerFulfilmentSessionResponse.class, AuthLevel.PARTNER),
    UPDATE_FULFILMENT_ENTITY_WITH_FORM_RESPONSE_ID(UpdateFulfilmentEntityWithFormResponseIdRequest.class, String.class,
            AuthLevel.PUBLIC),
    GET_PREV_FULFILMENT_ENTITY(GetPrevFulfilmentEntityRequest.class, GetPrevFulfilmentEntityResponse.class,
            AuthLevel.PUBLIC),
    GET_NEXT_FULFILMENT_ENTITY(GetNextFulfilmentEntityRequest.class, GetNextFulfilmentEntityResponse.class,
            AuthLevel.PUBLIC),
    GET_FULFILMENT_SESSION_INFO(GetFulfilmentSessionInfoRequest.class, GetFulfilmentSessionInfoResponse.class,
            AuthLevel.PUBLIC),
    GET_FULFILMENT_ENTITY_INFO(GetFulfilmentEntityInfoRequest.class, GetFulfilmentEntityInfoResponse.class,
            AuthLevel.PUBLIC),
    COMPLETE_FULFILMENT_SESSION(CompleteFulfilmentSessionRequest.class, String.class, AuthLevel.PUBLIC),
    UPDATE_FULFILMENT_PURCHASER(UpdateFulfilmentPurchaserRequest.class, UpdateFulfilmentPurchaserResponse.class,
            AuthLevel.PUBLIC),
    REFRESH_PYNG_CHECKOUT(RefreshPyngCheckoutRequest.class, RefreshPyngCheckoutResponse.class, AuthLevel.PUBLIC),
    /** An organiser reading their own wrapped data. */
    GET_SPORTSHUB_WRAPPED(GetWrappedRequest.class, GetWrappedResponse.class, AuthLevel.AUTHENTICATED),
    /** Anyone opening a wrapped share link. The wrappedId is the capability. */
    GET_SPORTSHUB_WRAPPED_BY_SHARE_ID(GetWrappedRequest.class, GetWrappedResponse.class, AuthLevel.PUBLIC),
    UPDATE_FULFILMENT_ENTITY_WITH_WAITLIST_DATA(UpdateFulfilmentEntityWithWaitlistDataRequest.class,
            UpdateFulfilmentEntityWithWaitlistDataResponse.class, AuthLevel.PUBLIC),
    // PUBLIC because Syrio is an external partner that cannot hold a Firebase ID
    // token. TODO: give Syrio its own API-key auth scheme as a follow-up.
    GET_SYRIO_EVENTS(GetSyrioEventsRequest.class, GetSyrioEventsResponse.class, AuthLevel.PUBLIC),
    GET_PARTNER_EVENTS(GetPartnerEventsRequest.class, GetPartnerEventsResponse.class, AuthLevel.PARTNER),
    GET_PARTNER_EVENT(GetPartnerEventRequest.class, GetPartnerEventResponse.class, AuthLevel.PARTNER),
    GET_PARTNER_EVENT_COLLECTION(GetPartnerEventCollectionRequest.class, GetPartnerEventCollectionResponse.class,
            AuthLevel.PARTNER),
    GET_PARTNER_USER(GetPartnerUserRequest.class, GetPartnerUserResponse.class, AuthLevel.PARTNER),
    GET_EVENT_BY_ID(GetEventByIdRequest.class, GetEventByIdResponse.class, AuthLevel.PUBLIC),
    GET_ORDER(GetOrderRequest.class, GetOrderResponse.class, AuthLevel.AUTHENTICATED),
    GET_TICKET(GetTicketRequest.class, Ticket.class, AuthLevel.AUTHENTICATED),
    ADD_ATTENDEE(AddAttendeeRequest.class, AddAttendeeResponse.class, AuthLevel.AUTHENTICATED),
    SET_ATTENDEE_TICKETS(SetAttendeeTicketsRequest.class, SetAttendeeTicketsResponse.class, AuthLevel.AUTHENTICATED),
    GET_EVENT_ATTENDEE_NAMES(GetEventAttendeeNamesRequest.class, GetEventAttendeeNamesResponse.class,
            AuthLevel.PUBLIC),
    BOOKING_APPROVAL(BookingApprovalRequest.class, BookingApprovalResponse.class, AuthLevel.AUTHENTICATED),
    PROVISION_USER(ProvisionUserRequest.class, ProvisionUserResponse.class, AuthLevel.AUTHENTICATED),
    CREATE_PROMO(CreatePromoRequest.class, PromoRecord.class, AuthLevel.AUTHENTICATED),
    UPDATE_PROMO(UpdatePromoRequest.class, PromoRecord.class, AuthLevel.AUTHENTICATED),
    DELETE_PROMO(DeletePromoRequest.class, DeletePromoResponse.class, AuthLevel.AUTHENTICATED),
    GET_PROMOS(GetPromosRequest.class, GetPromosResponse.class, AuthLevel.AUTHENTICATED),
    GET_PROMOS_FOR_EVENT(GetPromosForEventRequest.class, GetPromosForEventResponse.class, AuthLevel.PUBLIC),
    GET_PRICE_QUOTE(GetPriceQuoteRequest.class, PriceQuote.class, AuthLevel.PUBLIC);

    private final Class<?> requestClass;
    private final Class<?> responseClass;
    private final AuthLevel authLevel;

    EndpointType(Class<?> requestClass, Class<?> responseClass, AuthLevel authLevel) {
        this.requestClass = requestClass;
        this.responseClass = responseClass;
        this.authLevel = authLevel;
    }

}
