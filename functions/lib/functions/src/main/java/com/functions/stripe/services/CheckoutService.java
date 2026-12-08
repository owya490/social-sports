package com.functions.stripe.services;

import java.time.Instant;
import java.util.Optional;
import java.util.Objects;

import javax.annotation.Nonnull;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.functions.events.models.EventData;
import com.functions.events.models.ResolvedEventTicketType;
import com.functions.events.repositories.EventTicketTypeRepository;
import com.functions.events.repositories.EventsRepository;
import com.functions.events.services.EventTicketTypeService;
import com.functions.events.utils.EventsUtils;
import com.functions.firebase.services.FirebaseService;
import com.functions.fulfilment.exceptions.FulfilmentSnapshotChangedException;
import com.functions.fulfilment.models.FulfilmentInitialisationScope;
import com.functions.global.exceptions.NotFoundException;
import com.functions.pricing.models.PriceQuote;
import com.functions.pricing.services.PricingService;
import com.functions.stripe.config.StripeConfig;
import com.functions.stripe.config.StripeCustomFieldKeys;
import com.functions.stripe.exceptions.CheckoutDateTimeException;
import com.functions.stripe.exceptions.CheckoutVacancyException;
import com.functions.stripe.models.requests.CreateStripeCheckoutSessionRequest;
import com.functions.stripe.models.responses.CreateStripeCheckoutSessionResponse;
import com.functions.users.models.PrivateUserData;
import com.functions.users.services.Users;
import com.functions.users.utils.UsersUtils;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Transaction;
import com.stripe.exception.StripeException;
import com.stripe.model.Account;
import com.stripe.model.checkout.Session;
import com.stripe.param.checkout.SessionCreateParams;
import com.stripe.param.checkout.SessionCreateParams.PaymentIntentData.CaptureMethod;

/**
 * Service class for handling Stripe checkout operations.
 */
public class CheckoutService {
    private static final Logger logger = LoggerFactory.getLogger(CheckoutService.class);

    /**
     * Data transfer object holding Stripe session creation result.
     */
    private static record StripeSessionResult(@Nonnull String sessionId, @Nonnull String checkoutUrl) {}

    /**
     * Data transfer object holding the result of the checkout transaction.
     */
    private static record CheckoutTransactionResult(
            @Nonnull EventData eventData,
            @Nonnull String stripeAccountId,
            @Nonnull PriceQuote priceQuote) {}

    /**
     * Creates a Stripe checkout session for an event.
     * 
     * Flow:
     * 1. SPORTSHUB domain specific operations
     * 2. Create Stripe checkout session (external I/O) with retries - revert tickets transaction is this fails
     * 
     * @param request The checkout session request
     * @return Response containing the checkout URL
     */
    public static CreateStripeCheckoutSessionResponse createStripeCheckoutSession(
            CreateStripeCheckoutSessionRequest request, FulfilmentInitialisationScope scope) throws Exception {
        Objects.requireNonNull(scope, "Initialisation scope is required");
        logger.info("Creating checkout session for event {} ({} tickets)", request.eventId(), request.quantity());

        // Section A: Perform SPORTSHUB domain specific operations
        Instant validationTime = Instant.now();
        CheckoutTransactionResult checkoutTransactionResult = FirebaseService.createFirestoreTransaction(transaction -> {
            EventData eventData = EventsRepository.getActiveEventById(request.eventId(),
                    scope instanceof FulfilmentInitialisationScope.PartnerPublic ? false : request.isPrivate(), transaction)
                    .orElseThrow(() -> scope instanceof FulfilmentInitialisationScope.PartnerPublic
                            ? new NotFoundException("Event is not available")
                            : new CheckoutDateTimeException("Event " + request.eventId() + " is not available"));
            if (scope instanceof FulfilmentInitialisationScope.PartnerPublic) {
                ResolvedEventTicketType ticket = scope.validateEvent(
                        eventData, request.quantity(), request.eventTicketTypeId(), validationTime);
                scope.validatePaymentProvider(eventData, ticket);
                validateEventForCheckout(eventData, ticket, request.quantity(), validationTime);
            } else {
                EventsUtils.validateEventTiming(eventData);
                scope.validateBookingSnapshot(eventData,
                        EventTicketTypeService.resolveById(eventData, request.eventTicketTypeId()));
            }
            if ((scope instanceof FulfilmentInitialisationScope.PartnerPublic || scope.bookingSnapshot() != null)
                    && (Boolean.TRUE.equals(eventData.getBookingApprovalEnabled())
                            != (request.captureMethod() == CaptureMethod.MANUAL))) {
                throw new FulfilmentSnapshotChangedException("Event booking requirements changed; refresh and try again");
            }

            String organiserId = EventsUtils.extractOrganiserIdForEvent(eventData);
            PrivateUserData privateUserData = Users.getPrivateUserDataById(organiserId, Optional.of(transaction));
            
            String stripeAccountId = validateAndGetStripeAccount(organiserId, privateUserData);
            ResolvedEventTicketType ticketType = EventTicketTypeService.resolveById(eventData, request.eventTicketTypeId());
            PriceQuote priceQuote = PricingService.quote(eventData, ticketType, request.quantity(), validationTime, transaction);

            commitReservation(transaction, request, eventData, privateUserData, scope, validationTime);

            return new CheckoutTransactionResult(eventData, stripeAccountId, priceQuote);
        });
        logger.info("Reservation committed successfully for event {}", request.eventId());

        // Section B: Create Stripe session (external I/O) with retries
        StripeSessionResult sessionResult = createStripeSessionWithRetries(
                request,
                checkoutTransactionResult.eventData(),
                checkoutTransactionResult.stripeAccountId(),
                checkoutTransactionResult.priceQuote());
        logger.info("Stripe session {} created successfully for event {}", 
                sessionResult.sessionId(), checkoutTransactionResult.eventData().getEventId());

        logger.info("Checkout complete for event {}, organiser {}, account {}", 
                request.eventId(), EventsUtils.extractOrganiserIdForEvent(checkoutTransactionResult.eventData()), checkoutTransactionResult.stripeAccountId());

        return new CreateStripeCheckoutSessionResponse(
                sessionResult.checkoutUrl(),
                sessionResult.sessionId(),
                checkoutTransactionResult.stripeAccountId());
    }

    private static void validateEventForCheckout(EventData eventData, ResolvedEventTicketType ticketType,
            Integer quantity, Instant validationTime) throws Exception {
        EventsUtils.validateEventTiming(eventData, validationTime);

        if (!Boolean.TRUE.equals(eventData.getPaymentsActive())) {
            logger.error("Event " + eventData.getEventId() + " does not have payments enabled");
            throw new RuntimeException("Event " + eventData.getEventId() + " does not have payments enabled");
        }

        validateMaxTicketsPerTransaction(eventData, quantity);
        EventTicketTypeService.validateAvailability(ticketType, quantity);

        // Validate price
        Integer price = ticketType.getPrice();
        if (price == null || (price < StripeService.MIN_PRICE_AMOUNT_FOR_STRIPE_CHECKOUT && price != 0)) {
            logger.error("Event " + eventData.getEventId() + " invalid price: " + price);
            throw new RuntimeException("Event " + eventData.getEventId() + " invalid price: " + price);
        }
    }

    private static void validateMaxTicketsPerTransaction(EventData eventData, Integer quantity) {
        Integer maxTickets = eventData.getMaxTicketsPerTransaction();
        if (maxTickets != null && quantity != null && quantity > maxTickets) {
            throw new IllegalArgumentException(String.format(
                    "Requested %d tickets exceeds maxTicketsPerTransaction (%d) for event %s",
                    quantity, maxTickets, eventData.getEventId()));
        }
    }

    /**
     * Validates event parameters and commits the reservation in a Firestore transaction.
     * 
     * @param transaction Firestore transaction
     * @param request Original checkout request - contains event ID, quantity, etc.
     * @param eventData Event data - contains event details
     * @param privateUserData Private user data - contains organiser details
     */
    private static void commitReservation(Transaction transaction, CreateStripeCheckoutSessionRequest request, EventData eventData, PrivateUserData privateUserData, FulfilmentInitialisationScope scope, Instant validationTime) throws Exception {
        ResolvedEventTicketType ticketType = EventTicketTypeService.resolveById(eventData, request.eventTicketTypeId());
        validateEventForCheckout(eventData, ticketType, request.quantity(),
                scope instanceof FulfilmentInitialisationScope.PartnerPublic ? validationTime : Instant.now());

        Firestore db = FirebaseService.getFirestore();
        String organiserId = EventsUtils.extractOrganiserIdForEvent(eventData);

        DocumentReference eventRef = EventsUtils.getEventRef(db, request.eventId(),
                scope instanceof FulfilmentInitialisationScope.PartnerPublic ? false : request.isPrivate());
        DocumentReference organiserRef = UsersUtils.getUserRef(db, organiserId);

        boolean needsActivation = Boolean.FALSE.equals(privateUserData.getStripeAccountActive());
        EventTicketTypeService.reserveVacancy(transaction, eventRef, request.eventId(), ticketType, request.quantity());
        
        // Activate Stripe account if needed
        if (needsActivation) {
            transaction.update(organiserRef, "stripeAccountActive", true);
            logger.info("Activated Stripe account for organiser {}", organiserId);
        }
    }

    /**
     * Reverts the ticket reservation in case of Stripe session creation failure.
     * 
     * @param request Original checkout request
     */
    private static void revertReservation(CreateStripeCheckoutSessionRequest request) {
        try {
            FirebaseService.createFirestoreTransaction(transaction -> {
                Firestore db = FirebaseService.getFirestore();
                DocumentReference eventRef = EventsUtils.getEventRef(db, request.eventId(), request.isPrivate());
                
                DocumentSnapshot eventSnapshot = transaction.get(eventRef).get();
                
                if (eventSnapshot.exists()) {
                    EventData eventData = eventSnapshot.toObject(EventData.class);
                    if (eventData == null) {
                        throw new RuntimeException(
                                "Could not revert reservation: Event data null for " + request.eventId());
                    }
                    eventData.setEventId(request.eventId());
                    ResolvedEventTicketType ticketType = EventTicketTypeService.resolveById(eventData, request.eventTicketTypeId());
                    EventTicketTypeRepository.incrementVacancy(transaction, eventRef, ticketType,
                            request.quantity());
                    logger.info("Reverted reservation of {} tickets for event {} type {}",
                            request.quantity(), request.eventId(), ticketType.getId());
                } else {
                    logger.error("Could not revert reservation: Event {} not found", request.eventId());
                    throw new RuntimeException("Could not revert reservation: Event " + request.eventId() + " not found");
                }
                return null;
            });
        } catch (Exception e) {
            logger.error("Failed to revert reservation for event {}: {}", request.eventId(), e.getMessage(), e);
            throw new RuntimeException("Failed to revert reservation: " + e.getMessage(), e);
        }
    }

    /**
     * Creates a Stripe checkout session with retries and backoff.
     * If all retries fail, it triggers a reservation revert.
     */
    private static StripeSessionResult createStripeSessionWithRetries(
            CreateStripeCheckoutSessionRequest request,
            EventData eventData,
            String stripeAccountId,
            PriceQuote priceQuote) {
        
        StripeSessionResult sessionResult = null;
        int maxRetries = 5;
        int retryCount = 0;
        long backoffMillis = 1000;
        boolean success = false;

        while (retryCount < maxRetries) {
            try {
                sessionResult = createStripeSession(request, eventData, stripeAccountId, priceQuote);
                success = true;
                break; 
            } catch (StripeException e) {
                retryCount++;
                logger.warn("Stripe session creation failed (attempt {}/{}), retrying in {}ms: {}", 
                        retryCount, maxRetries, backoffMillis, e.getMessage());
                
                if (retryCount >= maxRetries) {
                    logger.error("Max retries reached for Stripe session creation");
                    break;
                }

                try {
                    Thread.sleep(backoffMillis);
                } catch (InterruptedException ie) {
                     Thread.currentThread().interrupt();
                     break;
                }
                backoffMillis *= 2; 
            } catch (Exception e) {
                logger.error("Unexpected error during Stripe session creation: {}", e.getMessage(), e);
                break;
            }
        }

        if (!success || sessionResult == null) {
             logger.info("Reverting reservation due to Stripe session failure...");
             revertReservation(request);
             throw new RuntimeException("Stripe session creation failed and reservation was reverted.");
        }
        
        return sessionResult;
    }

    /**
     * Creates a Stripe checkout session OUTSIDE any transaction.
     */
    private static StripeSessionResult createStripeSession(
            CreateStripeCheckoutSessionRequest request,
            EventData eventData,
            String stripeAccountId,
            PriceQuote priceQuote) throws StripeException {
        
        ResolvedEventTicketType ticketType = EventTicketTypeService.resolveById(eventData, request.eventTicketTypeId());
        long totalOrderPrice = priceQuote.totalCents();

        // Build Stripe checkout session parameters
        SessionCreateParams.Builder paramsBuilder = SessionCreateParams.builder()
                .setMode(SessionCreateParams.Mode.PAYMENT)
                .putMetadata("eventId", eventData.getEventId())
                .putMetadata("isPrivate", request.isPrivate().toString())
                .putMetadata("fulfilmentSessionId", 
                        request.fulfilmentSessionId() != null ? request.fulfilmentSessionId() : "")
                .putMetadata("endFulfilmentEntityId", 
                        request.endFulfilmentEntityId() != null ? request.endFulfilmentEntityId() : "")
                .putMetadata("eventTicketTypeId", ticketType.getId())
                .addCustomField(SessionCreateParams.CustomField.builder()
                        .setKey(StripeCustomFieldKeys.ATTENDEE_FULL_NAME)
                        .setLabel(SessionCreateParams.CustomField.Label.builder()
                                .setType(SessionCreateParams.CustomField.Label.Type.CUSTOM)
                                .setCustom("Full name for booking")
                                .build())
                        .setType(SessionCreateParams.CustomField.Type.TEXT)
                        .build())
                .addCustomField(SessionCreateParams.CustomField.builder()
                        .setKey(StripeCustomFieldKeys.ATTENDEE_PHONE)
                        .setLabel(SessionCreateParams.CustomField.Label.builder()
                                .setType(SessionCreateParams.CustomField.Label.Type.CUSTOM)
                                .setCustom("Phone number")
                                .build())
                        .setType(SessionCreateParams.CustomField.Type.TEXT)
                        .build())
                .setSuccessUrl(request.successUrl())
                .setCancelUrl(request.cancelUrl())
                .setExpiresAt(Instant.now().getEpochSecond() + StripeConfig.CHECKOUT_SESSION_EXPIRY_SECONDS)
                .setPaymentIntentData(SessionCreateParams.PaymentIntentData.builder()
                        .setApplicationFeeAmount(PricingService.calculateSportsHubFee(totalOrderPrice, eventData.getOrganiserId()))
                        .setCaptureMethod(request.captureMethod())
                        .build());

        if (priceQuote.discountCents() <= 0) {
            paramsBuilder.addLineItem(buildLineItem(
                    eventData, request, ticketType, priceQuote.unitPriceCents(), request.quantity(), null));
        } else {
            // Split into at most 2 integer-cent line items so the Stripe total is exact while
            // still allowing Stripe promotion codes on the checkout session.
            long quantity = request.quantity();
            long baseUnit = totalOrderPrice / quantity;
            long remainder = totalOrderPrice % quantity;
            String description = priceQuote.appliedPromoNames().isEmpty()
                    ? null
                    : String.join(", ", priceQuote.appliedPromoNames());

            if (remainder == 0) {
                paramsBuilder.addLineItem(buildLineItem(eventData, request, ticketType, baseUnit, quantity, description));
            } else {
                paramsBuilder.addLineItem(buildLineItem(
                        eventData, request, ticketType, baseUnit, quantity - remainder, description));
                paramsBuilder.addLineItem(buildLineItem(
                        eventData, request, ticketType, baseUnit + 1, remainder, description));
            }
            paramsBuilder.putMetadata("promoDiscount", String.valueOf(priceQuote.discountCents()));
            paramsBuilder.putMetadata("originalUnitAmount", String.valueOf(priceQuote.unitPriceCents()));
        }

        // Add Stripe fee if passed to customer
        Boolean stripeFeeToCustomer = eventData.getStripeFeeToCustomer();
        if (stripeFeeToCustomer != null && Boolean.TRUE.equals(stripeFeeToCustomer) && totalOrderPrice != 0) {
            long stripeFee = StripeConfig.calculateStripeFee(totalOrderPrice, eventData.getOrganiserId());
            logger.info("Stripe surcharge calculated: {} cents for event {} (total={}, quantity={})",
                    stripeFee, eventData.getEventId(), totalOrderPrice, request.quantity());

            paramsBuilder.addShippingOption(SessionCreateParams.ShippingOption.builder()
                    .setShippingRateData(SessionCreateParams.ShippingOption.ShippingRateData.builder()
                            .setDisplayName("Stripe Platform Fee")
                            .setFixedAmount(SessionCreateParams.ShippingOption.ShippingRateData.FixedAmount.builder()
                                    .setAmount(stripeFee)
                                    .setCurrency(StripeConfig.CURRENCY)
                                    .build())
                            .setType(SessionCreateParams.ShippingOption.ShippingRateData.Type.FIXED_AMOUNT)
                            .build())
                    .build());
        }

        // Add promotional codes if enabled
        Boolean promotionalCodesEnabled = eventData.getPromotionalCodesEnabled();
        if (promotionalCodesEnabled != null && Boolean.TRUE.equals(promotionalCodesEnabled)) {
            paramsBuilder.setAllowPromotionCodes(true);
        }

        // Create Stripe checkout session with connected account
        SessionCreateParams params = paramsBuilder.build();
        
        Session session = Session.create(params, 
                com.stripe.net.RequestOptions.builder()
                        .setStripeAccount(stripeAccountId)
                        .build());
            
        logger.info("Created Stripe checkout session {} for event {}", session.getId(), eventData.getEventId());

        return new StripeSessionResult(session.getId(), session.getUrl());
    }

    private static SessionCreateParams.LineItem buildLineItem(
            EventData eventData,
            CreateStripeCheckoutSessionRequest request,
            ResolvedEventTicketType ticketType,
            long unitAmount,
            long quantity,
            String description) {
        SessionCreateParams.LineItem.PriceData.ProductData.Builder productBuilder =
                SessionCreateParams.LineItem.PriceData.ProductData.builder()
                        .setName(eventData.getName() != null ? eventData.getName() : "")
                        .putMetadata("eventId", eventData.getEventId())
                        .putMetadata("isPrivate", request.isPrivate().toString())
                        .putMetadata("eventTicketTypeId", ticketType.getId());
        if (description != null && !description.isBlank()) {
            productBuilder.setDescription(description);
        }
        return SessionCreateParams.LineItem.builder()
                .setPriceData(SessionCreateParams.LineItem.PriceData.builder()
                        .setCurrency(StripeConfig.CURRENCY)
                        .setProductData(productBuilder.build())
                        .setUnitAmount(unitAmount)
                        .build())
                .setQuantity(quantity)
                .build();
    }

    /**
     * Performs Stripe API call if needed.
     * Returns the active Stripe account ID or throws exception.
     */
    private static String validateAndGetStripeAccount(String organiserId, PrivateUserData organiser) throws StripeException {
        try {
            if (organiser == null) {
                logger.error("Organiser " + organiserId + " data is null");
                throw new RuntimeException("Organiser " + organiserId + " data is null");
            }

            String stripeAccountId = organiser.getStripeAccount();
            if (stripeAccountId == null || stripeAccountId.isEmpty()) {
                logger.error("Organiser " + organiserId + " has no Stripe account");
                throw new RuntimeException("Organiser " + organiserId + " has no Stripe account");
            }

            // Only call Stripe API if account is marked inactive
            if (Boolean.FALSE.equals(organiser.getStripeAccountActive())) {
                Account account = Account.retrieve(stripeAccountId);
                if (!account.getChargesEnabled() || !account.getDetailsSubmitted()) {
                    logger.error("Stripe account " + stripeAccountId + " not ready: chargesEnabled=" + account.getChargesEnabled() + ", detailsSubmitted=" + account.getDetailsSubmitted());
                    throw new RuntimeException("Stripe account " + stripeAccountId + 
                            " not ready: chargesEnabled=" + account.getChargesEnabled() + 
                            ", detailsSubmitted=" + account.getDetailsSubmitted());
                }
                logger.info("Stripe account {} is active, will update in transaction", stripeAccountId);
            }

            return stripeAccountId;
        } catch (StripeException e) {
            logger.error("Stripe validation failed for organiser {}: {}", organiserId, e.getMessage(), e);
            throw e;
        } catch (Exception e) {
            logger.error("Organiser validation failed for {}: {}", organiserId, e.getMessage(), e);
            throw e;
        }
    }
}
