package com.functions.stripe.services;

import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.functions.stripe.exceptions.CheckoutDateTimeException;
import com.functions.fulfilment.exceptions.FulfilmentSnapshotChangedException;
import com.functions.fulfilment.models.FulfilmentInitialisationScope;
import com.functions.global.exceptions.NotFoundException;
import com.functions.stripe.exceptions.CheckoutVacancyException;
import com.functions.stripe.models.PaymentIntentStatus;
import com.functions.stripe.models.requests.CreateStripeCheckoutSessionRequest;
import com.functions.stripe.models.responses.CreateStripeCheckoutSessionResponse;
import com.functions.utils.UrlUtils;
import com.google.cloud.Timestamp;
import com.stripe.exception.InvalidRequestException;
import com.stripe.exception.StripeException;
import com.stripe.model.PaymentIntent;
import com.stripe.model.Refund;
import com.stripe.model.checkout.Session;
import com.stripe.net.RequestOptions;
import com.stripe.param.PaymentIntentCancelParams;
import com.stripe.param.PaymentIntentCaptureParams;
import com.stripe.param.RefundCreateParams;
import com.stripe.param.checkout.SessionCreateParams.PaymentIntentData.CaptureMethod;

/**
 * Service class for Stripe operations.
 */
public class StripeService {
    private static final Logger logger = LoggerFactory.getLogger(StripeService.class);

    // https://docs.stripe.com/api/charges#:~:text=The%20minimum%20amount%20is%20%240.50%20US%20or%20equivalent%20in%20charge%20currency.
    public static final int MIN_PRICE_AMOUNT_FOR_STRIPE_CHECKOUT = 50;

    /**
     * Gets a Stripe checkout URL for the specified event.
     *
     * @param eventId               The event ID to create a checkout for
     * @param isPrivate             Whether the event is private
     * @param numTickets            Number of tickets to purchase
     * @param successUrl            Optional success URL (defaults to event success
     *                              page)
     * @param cancelUrl             Optional cancel URL (defaults to home page)
     * @param fulfilmentSessionId   The fulfilment session ID
     * @param endFulfilmentEntityId The end fulfilment entity ID
     * @return The Stripe checkout URL
     * @throws CheckoutDateTimeException if getStripeCheckoutFromEventId rejects checkout
     *                                   because the event is not currently open
     * @throws CheckoutVacancyException  if getStripeCheckoutFromEventId rejects checkout
     *                                   because capacity is unavailable
     * @throws RuntimeException          if checkout creation fails for any other reason
     */
    public static CreateStripeCheckoutSessionResponse getStripeCheckoutUrl(String eventId, boolean isPrivate, Integer numTickets,
            Optional<String> successUrl, Optional<String> cancelUrl, String fulfilmentSessionId,
            String endFulfilmentEntityId, String eventTicketTypeId, FulfilmentInitialisationScope scope,
            Timestamp fulfilmentSessionStartTime) {

        String newSuccessUrl = successUrl.orElse(
                UrlUtils.getUrlWithCurrentEnvironment(String.format("/event/success/%s", eventId))
                        .orElse(UrlUtils.SPORTSHUB_URL));

        String newCancelUrl = cancelUrl.orElse(
                UrlUtils.getUrlWithCurrentEnvironment("/")
                        .orElse(UrlUtils.SPORTSHUB_URL));

        logger.info(
                "Getting Stripe checkout URL for event ID: {}, isPrivate: {}, numTickets: {}, " +
                        "successUrl: {}, cancelUrl: {}, fulfilmentSessionId: {}, eventTicketTypeId: {}",
                eventId, isPrivate, numTickets, newSuccessUrl, newCancelUrl, fulfilmentSessionId, eventTicketTypeId);

        CreateStripeCheckoutSessionRequest request = new CreateStripeCheckoutSessionRequest(
                eventId,
                isPrivate,
                numTickets,
                newCancelUrl,
                newSuccessUrl,
                fulfilmentSessionId,
                endFulfilmentEntityId,
                CaptureMethod.AUTOMATIC,
                eventTicketTypeId,
                fulfilmentSessionStartTime);

        return getStripeCheckoutFromEventId(request, scope);
    }

    /**
     * Gets a delayed Stripe checkout URL for the specified event which has manual
     * funds capture.
     *
     * @param eventId               The event ID to create a checkout for
     * @param isPrivate             Whether the event is private
     * @param numTickets            Number of tickets to purchase
     * @param successUrl            Optional success URL (defaults to event success
     *                              page)
     * @param cancelUrl             Optional cancel URL (defaults to home page)
     * @param fulfilmentSessionId   The fulfilment session ID
     * @param endFulfilmentEntityId The end fulfilment entity ID
     * @return The Stripe checkout URL
     * @throws CheckoutDateTimeException if getStripeCheckoutFromEventId rejects checkout
     *                                   because the event is not currently open
     * @throws CheckoutVacancyException  if getStripeCheckoutFromEventId rejects checkout
     *                                   because capacity is unavailable
     * @throws RuntimeException          if checkout creation fails for any other reason
     */
    public static CreateStripeCheckoutSessionResponse getDelayedStripeCheckoutUrl(String eventId, boolean isPrivate, Integer numTickets,
            Optional<String> successUrl, Optional<String> cancelUrl, String fulfilmentSessionId,
            String endFulfilmentEntityId, String eventTicketTypeId, FulfilmentInitialisationScope scope,
            Timestamp fulfilmentSessionStartTime) {

        String newSuccessUrl = successUrl.orElse(
                UrlUtils.getUrlWithCurrentEnvironment(String.format("/event/success/%s", eventId))
                        .orElse(UrlUtils.SPORTSHUB_URL));

        String newCancelUrl = cancelUrl.orElse(
                UrlUtils.getUrlWithCurrentEnvironment("/")
                        .orElse(UrlUtils.SPORTSHUB_URL));

        logger.info(
                "Getting delayed Stripe checkout URL for event ID: {}, isPrivate: {}, numTickets: {}, " +
                        "successUrl: {}, cancelUrl: {}, fulfilmentSessionId: {}, eventTicketTypeId: {}",
                eventId, isPrivate, numTickets, newSuccessUrl, newCancelUrl, fulfilmentSessionId, eventTicketTypeId);

        CreateStripeCheckoutSessionRequest request = new CreateStripeCheckoutSessionRequest(
                eventId,
                isPrivate,
                numTickets,
                newCancelUrl,
                newSuccessUrl,
                fulfilmentSessionId,
                endFulfilmentEntityId,
                CaptureMethod.MANUAL,
                eventTicketTypeId,
                fulfilmentSessionStartTime);

        return getStripeCheckoutFromEventId(request, scope);
    }

    public static CreateStripeCheckoutSessionResponse getStripeCheckoutFromEventId(CreateStripeCheckoutSessionRequest request,
            FulfilmentInitialisationScope scope) {
        try {
            CreateStripeCheckoutSessionResponse response = CheckoutService.createStripeCheckoutSession(request, scope);

            if (response == null || response.url() == null) {
                logger.error("Received null or invalid response from CheckoutService for event ID: {}",
                        request.eventId());
                throw new RuntimeException("Failed to get Stripe checkout URL - null response");
            }

            logger.info("Successfully retrieved Stripe checkout URL for event ID: {}", request.eventId());

            return response;
        } catch (FulfilmentSnapshotChangedException e) {
            logger.warn("Cannot checkout for event {}: booking details changed", request.eventId());
            throw e;
        } catch (CheckoutDateTimeException e) {
            // We don't need to log error and alert for this error because this
            // time based error is out of our direct control.
            // We should just reject silently and prevent the entire checkout transaction
            // from going ahead.
            logger.warn("Cannot checkout for event {}: time based error: {}", request.eventId(), e);
            throw e;
        } catch (CheckoutVacancyException e) {
            // We don't need to log error and alert for this error because this
            // vacancy based error is out of our direct control.
            // We should just reject silently and prevent the entire checkout transaction
            // from going ahead.
            logger.warn("Cannot checkout for event {}: vacancy based error: {}", request.eventId(), e);
            throw e;
        } catch (Exception e) {
            if (scope instanceof FulfilmentInitialisationScope.PartnerPublic
                    && (e instanceof NotFoundException || e instanceof IllegalArgumentException)) {
                throw (RuntimeException) e;
            }
            logger.error("Failed to create Stripe checkout session for event ID {}: {}", request.eventId(),
                    e.getMessage());
            throw new RuntimeException("Failed to create Stripe checkout session", e);
        }
    }

    /**
     * Expires a Stripe Checkout Session for a connected account.
     * Stripe's expire endpoint is synchronous and returns the updated Checkout Session.
     * Only sessions in {@code open} status are expireable; if the session is already
     * {@code expired}, this is treated as success.
     *
     * @return true when the session is in {@code expired} status (already expired or
     *         expired by this call), false when Stripe returns an unexpected status.
     * @throws StripeException if retrieval or expiry fails
     */
    public static boolean expireCheckoutSession(String checkoutSessionId, String stripeAccountId)
            throws StripeException {
        RequestOptions requestOptions = RequestOptions.builder()
                .setStripeAccount(stripeAccountId)
                .build();

        Session stripeSession = Session.retrieve(checkoutSessionId, requestOptions);
        if (isSessionExpired(stripeSession)) {
            logger.info("Stripe checkout session {} is already expired", checkoutSessionId);
            return true;
        }

        Session expiredSession = stripeSession.expire(requestOptions);
        if (isSessionExpired(expiredSession)) {
            logger.info("Expired Stripe checkout session {}", checkoutSessionId);
            return true;
        }

        logger.error("Stripe checkout session {} expire call failed with status: {}",
                checkoutSessionId, expiredSession.getStatus());
        return false;
    }

    /**
     * Retrieves a PaymentIntent from Stripe.
     *
     * @param paymentIntentId The Stripe PaymentIntent ID to retrieve
     * @param stripeAccountId The connected Stripe account ID (for Connect accounts)
     * @return The retrieved PaymentIntent
     * @throws StripeException if the retrieve operation fails
     */
    public static PaymentIntent retrievePaymentIntent(String paymentIntentId, String stripeAccountId)
            throws StripeException {
        logger.info("Retrieving PaymentIntent: {} for Stripe account: {}", paymentIntentId, stripeAccountId);

        PaymentIntent paymentIntent = PaymentIntent.retrieve(
                paymentIntentId,
                RequestOptions.builder()
                        .setStripeAccount(stripeAccountId)
                        .build());

        logger.info("Retrieved PaymentIntent: {}, status: {}", paymentIntent.getId(), paymentIntent.getStatus());
        return paymentIntent;
    }

    /**
     * Captures an authorized PaymentIntent.
     * After the payment method is authorized, the PaymentIntent status transitions
     * to requires_capture.
     * This captures the total authorized amount by default.
     *
     * @param paymentIntentId The Stripe PaymentIntent ID to capture
     * @param stripeAccountId The connected Stripe account ID (for Connect accounts)
     * @return The captured PaymentIntent
     * @throws StripeException if the capture operation fails
     */
    public static PaymentIntent capturePaymentIntent(String paymentIntentId, String stripeAccountId)
            throws StripeException {
        logger.info("Capturing PaymentIntent: {} for Stripe account: {}", paymentIntentId, stripeAccountId);

        PaymentIntent paymentIntent = PaymentIntent.retrieve(
                paymentIntentId,
                RequestOptions.builder()
                        .setStripeAccount(stripeAccountId)
                        .build());

        PaymentIntentCaptureParams params = PaymentIntentCaptureParams.builder().build();

        PaymentIntent capturedPaymentIntent = paymentIntent.capture(
                params,
                RequestOptions.builder()
                        .setStripeAccount(stripeAccountId)
                        .build());

        logger.info("Successfully captured PaymentIntent: {}, status: {}",
                capturedPaymentIntent.getId(), capturedPaymentIntent.getStatus());

        return capturedPaymentIntent;
    }

    /**
     * Cancels a PaymentIntent.
     * Use this when the booking is rejected either by default or by the organiser.
     *
     * @param paymentIntentId The Stripe PaymentIntent ID to cancel
     * @param stripeAccountId The connected Stripe account ID (for Connect accounts)
     * @return The canceled PaymentIntent
     * @throws StripeException if the cancel operation fails
     */
    public static PaymentIntent cancelPaymentIntent(String paymentIntentId, String stripeAccountId)
            throws StripeException {
        logger.info("Canceling PaymentIntent: {} for Stripe account: {}", paymentIntentId, stripeAccountId);

        PaymentIntent paymentIntent = PaymentIntent.retrieve(
                paymentIntentId,
                RequestOptions.builder()
                        .setStripeAccount(stripeAccountId)
                        .build());

        PaymentIntentCancelParams params = PaymentIntentCancelParams.builder().build();

        PaymentIntent canceledPaymentIntent = paymentIntent.cancel(
                params,
                RequestOptions.builder()
                        .setStripeAccount(stripeAccountId)
                        .build());

        logger.info("Successfully canceled PaymentIntent: {}, status: {}",
                canceledPaymentIntent.getId(), canceledPaymentIntent.getStatus());

        return canceledPaymentIntent;
    }

    /**
     * Gives the buyer their money back: releases a card hold, or refunds a captured payment in full.
     * Does nothing when the money was already returned.
     *
     * @throws StripeException if Stripe did not accept the cancellation or refund
     */
    public static void returnPayment(String paymentIntentId, String stripeAccountId) throws StripeException {
        PaymentIntent paymentIntent = retrievePaymentIntent(paymentIntentId, stripeAccountId);
        if (PaymentIntentStatus.CANCELED.matches(paymentIntent.getStatus())) {
            return;
        }
        if (PaymentIntentStatus.REQUIRES_CAPTURE.matches(paymentIntent.getStatus())) {
            cancelPaymentIntent(paymentIntentId, stripeAccountId);
            return;
        }

        RefundCreateParams.Builder params = RefundCreateParams.builder().setPaymentIntent(paymentIntentId);
        // Stripe rejects refund_application_fee on a payment that has no application fee.
        Long applicationFee = paymentIntent.getApplicationFeeAmount();
        if (applicationFee != null && applicationFee > 0) {
            params.setRefundApplicationFee(true);
        }
        try {
            Refund refund = Refund.create(params.build(),
                    RequestOptions.builder().setStripeAccount(stripeAccountId).build());
            logger.info("Refunded PaymentIntent: {}, refund: {}, status: {}",
                    paymentIntentId, refund.getId(), refund.getStatus());
            if ("failed".equals(refund.getStatus()) || "canceled".equals(refund.getStatus())) {
                throw new IllegalStateException("Refund " + refund.getId() + " has status " + refund.getStatus());
            }
            if ("pending".equals(refund.getStatus())) {
                // Stripe holds a refund as pending while the organiser's balance is too low, and it can fail later.
                logger.error("Refund {} for PaymentIntent {} is pending. Check that it completes. account={}",
                        refund.getId(), paymentIntentId, stripeAccountId);
            }
        } catch (InvalidRequestException e) {
            if (!"charge_already_refunded".equals(e.getCode())) {
                throw e;
            }
        }
    }

    private static boolean isSessionExpired(Session session) {
        return "expired".equals(session.getStatus());
    }
}
