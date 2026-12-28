package com.functions.fulfilment.services;

import static com.functions.fulfilment.services.FulfilmentService.getEndFulfilmentEntityId;

import java.util.AbstractMap.SimpleEntry;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.functions.events.models.EventData;
import com.functions.events.models.ResolvedEventTicketType;
import com.functions.events.services.EventTicketTypeService;
import com.functions.fulfilment.models.FulfilmentSessionService;
import com.functions.fulfilment.models.FulfilmentInitialisationScope;
import com.functions.fulfilment.models.fulfilmentEntities.DelayedStripeFulfilmentEntity;
import com.functions.fulfilment.models.fulfilmentEntities.EndFulfilmentEntity;
import com.functions.fulfilment.models.fulfilmentEntities.FormsFulfilmentEntity;
import com.functions.fulfilment.models.fulfilmentEntities.FulfilmentEntity;
import com.functions.fulfilment.models.fulfilmentEntities.FulfilmentEntityType;
import com.functions.fulfilment.models.fulfilmentSession.BookingApprovalFulfilmentSession;
import com.functions.pricing.models.PriceQuote;
import com.functions.stripe.exceptions.CheckoutDateTimeException;
import com.functions.stripe.exceptions.CheckoutVacancyException;
import com.functions.stripe.services.StripeService;
import com.functions.utils.UrlUtils;
import com.google.cloud.Timestamp;

public class BookingApprovalFulfilmentService implements FulfilmentSessionService<BookingApprovalFulfilmentSession> {

    private static final Logger logger = LoggerFactory.getLogger(BookingApprovalFulfilmentService.class);

    public BookingApprovalFulfilmentSession initFulfilmentSession(String fulfilmentSessionId, EventData eventData,
            Integer numTickets, String eventTicketTypeId, FulfilmentInitialisationScope scope) throws Exception {
        String eventId = eventData.getEventId();
        try {
            Timestamp sessionStartTime = Timestamp.now();
            ResolvedEventTicketType ticketType = EventTicketTypeService.resolveById(eventData, eventTicketTypeId);
            StripeCheckoutDetails checkout = constructBookingApprovalFulfilmentEntities(
                    eventId, eventData, numTickets, fulfilmentSessionId, eventTicketTypeId, scope, sessionStartTime);
            logger.info(
                    "Constructed checkout fulfilment entities for event ID: {}, numTickets: {}, fulfilmentSessionId: {}, entityTypes: {}",
                    eventId, numTickets, fulfilmentSessionId,
                    checkout.entities().stream()
                            .map(e -> e.getValue().getType())
                            .collect(Collectors.toList()));
            logger.debug("Constructed fulfilment entities (full): {}",
                    checkout.entities().stream()
                            .map(SimpleEntry::getValue)
                            .collect(Collectors.toList()));

            SimpleEntry<Map<String, FulfilmentEntity>, List<String>> orderedFulfilmentEntities = FulfilmentSessionService
                    .getOrderedFulfilmentEntities(checkout.entities());
            Map<String, FulfilmentEntity> entityMap = orderedFulfilmentEntities.getKey();
            List<String> entityOrder = orderedFulfilmentEntities.getValue();

            PriceQuote priceQuote = checkout.priceQuote();
            BookingApprovalFulfilmentSession session = BookingApprovalFulfilmentSession.builder()
                    .fulfilmentSessionStartTime(sessionStartTime)
                    .eventData(eventData)
                    .fulfilmentEntityMap(entityMap).fulfilmentEntityIds(entityOrder)
                    .numTickets(numTickets)
                    .eventTicketTypeId(ticketType.getId())
                    .eventTicketTypeName(ticketType.getName())
                    .price(priceQuote.unitPriceCents())
                    .discount(priceQuote.discountCents())
                    .build();

            return session;

            // TODO double check if this is the correct exception to catch
        } catch (CheckoutDateTimeException e) {
            // Don't log error and alert for error that is outside of our direct control
            // because this is a time based error.
            logger.warn("Cannot booking approval checkout for event {}: time based error: {}", eventId, e);
            throw e;
        } catch (CheckoutVacancyException e) {
            // Don't log error and alert for error that is outside of our direct control
            // because this is a vacancy error.
            logger.warn("Cannot booking approval checkout for event {}: vacancy error: {}", eventId, e);
            throw e;
        } catch (Exception e) {
            logger.error("Failed to init booking approval checkout fulfilment session: {}", eventId, e);
            throw e;
        }
    }

    private static StripeCheckoutDetails constructBookingApprovalFulfilmentEntities(
            String eventId, EventData eventData, Integer numTickets, String fulfilmentSessionId,
            String eventTicketTypeId, FulfilmentInitialisationScope scope, Timestamp sessionStartTime) throws Exception {
        // Pair of FulfilmentEntityId and FulfilmentEntity
        List<SimpleEntry<String, FulfilmentEntity>> fulfilmentEntities = new ArrayList<>();

        List<FulfilmentEntity> tempEntities = new ArrayList<>();

        // 1. FORMS entities - one for each ticket
        try {
            Optional<String> formId = EventTicketTypeService.resolveFormId(eventData, eventTicketTypeId);
            if (formId.isPresent()) {
                for (int i = 0; i < numTickets; i++) {
                    tempEntities.add(
                            FormsFulfilmentEntity.builder().formId(formId.get()).eventId(eventId)
                                    .formResponseId(null)
                                    .type(FulfilmentEntityType.FORMS).build());
                }
            }
        } catch (Exception e) {
            logger.error("[BookingApprovalFulfilmentService] Error constructing FORMS entities for event ID: {}", eventId, e);
            throw new RuntimeException(
                    "[BookingApprovalFulfilmentService] Failed to construct FORMS entities for event ID: " + eventId, e);
        }

        // 2. DELAYED_STRIPE entity (will be updated with correct success URL later)
        tempEntities.add(DelayedStripeFulfilmentEntity.builder().url("") // Placeholder URL
                .type(FulfilmentEntityType.DELAYED_STRIPE).build());

        // 3. END entity — append ?fulfilmentSessionType=BOOKING_APPROVAL so the success page
        // renders the "awaiting organiser approval" variant instead of the standard purchase confirmation.
        tempEntities.add(EndFulfilmentEntity.builder()
                .url(UrlUtils
                        .getUrlWithCurrentEnvironment(
                                String.format("/event/success/%s?fulfilmentSessionType=BOOKING_APPROVAL", eventId))
                        .orElse(UrlUtils.SPORTSHUB_URL + "/dashboard"))
                .type(FulfilmentEntityType.END).build());

        List<String> entityIds = new ArrayList<>();
        PriceQuote priceQuote = null;
        for (int i = 0; i < tempEntities.size(); i++) {
            entityIds.add(UUID.randomUUID().toString());
        }

        String endFulfilmentEntityId = getEndFulfilmentEntityId(eventId, tempEntities, entityIds);

        // TODO: simplify this piece of code once we modularise delayed stripe checkout python
        // logic
        for (int i = 0; i < tempEntities.size(); i++) {
            FulfilmentEntity entity = tempEntities.get(i);
            String entityId = entityIds.get(i);

            if (entity.getType() == FulfilmentEntityType.DELAYED_STRIPE) {
                String prevEntityId = (i - 1 >= 0) ? entityIds.get(i - 1) : null;
                String cancelUrl = prevEntityId != null
                        ? UrlUtils
                                .getUrlWithCurrentEnvironment(String.format("/fulfilment/%s/%s",
                                        fulfilmentSessionId, prevEntityId))
                                .orElse(UrlUtils.getUrlWithCurrentEnvironment("/event/" + eventId)
                                        .orElse(UrlUtils.SPORTSHUB_URL))
                        : UrlUtils.getUrlWithCurrentEnvironment("/event/" + eventId).orElse(UrlUtils.SPORTSHUB_URL);

                String bookingApprovalSuccessUrl = UrlUtils
                        .getUrlWithCurrentEnvironment(
                                String.format("/event/success/%s?fulfilmentSessionType=BOOKING_APPROVAL", eventId))
                        .orElse(UrlUtils.SPORTSHUB_URL);

                var delayedStripeCheckout = StripeService.getDelayedStripeCheckoutUrl(eventId,
                        eventData.getIsPrivate(), numTickets, Optional.of(bookingApprovalSuccessUrl),
                        Optional.of(cancelUrl),
                        fulfilmentSessionId, endFulfilmentEntityId, eventTicketTypeId, scope, sessionStartTime);

                logger.info("Created delayed Stripe checkout link for event ID {}", eventId);
                logger.debug("Delayed Stripe checkout link: {}", delayedStripeCheckout.url());
                priceQuote = delayedStripeCheckout.priceQuote();
                entity = DelayedStripeFulfilmentEntity.builder().url(delayedStripeCheckout.url())
                        .stripeCheckoutSessionId(delayedStripeCheckout.stripeCheckoutSessionId())
                        .stripeAccountId(delayedStripeCheckout.stripeAccountId())
                        .type(FulfilmentEntityType.DELAYED_STRIPE).build();
                fulfilmentEntities.add(new SimpleEntry<>(entityId, entity));
            } else {
                fulfilmentEntities.add(new SimpleEntry<>(entityId, entity));
            }
        }

        if (priceQuote == null) {
            throw new IllegalStateException("Missing Stripe quote for session " + fulfilmentSessionId);
        }
        return new StripeCheckoutDetails(fulfilmentEntities, priceQuote);
    }
}
