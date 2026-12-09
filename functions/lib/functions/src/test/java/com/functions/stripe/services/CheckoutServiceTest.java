package com.functions.stripe.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import com.functions.events.models.EventData;
import com.functions.events.models.EventPromo;
import com.functions.events.models.EventTicketType;
import com.functions.events.services.EventTicketTypeService;
import com.functions.firebase.services.FirebaseService;
import com.functions.fulfilment.models.FulfilmentInitialisationScope;
import com.functions.global.exceptions.NotFoundException;
import java.util.function.Consumer;
import com.functions.events.models.PaymentProvider;
import com.functions.pricing.promo.models.EarlyBirdPromo;
import com.functions.pricing.promo.models.GroupDealPromo;
import com.functions.pricing.promo.models.PromoAmountType;
import com.functions.pricing.promo.repositories.PromoRepository;
import com.functions.pricing.services.PricingService;
import com.functions.stripe.exceptions.CheckoutDateTimeException;
import com.functions.stripe.models.requests.CreateStripeCheckoutSessionRequest;
import com.functions.users.models.PrivateUserData;
import com.functions.users.services.Users;
import com.google.api.core.ApiFutures;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Transaction;
import com.stripe.model.Account;
import com.stripe.model.checkout.Session;
import com.stripe.net.RequestOptions;
import com.stripe.param.checkout.SessionCreateParams;
import com.stripe.param.checkout.SessionCreateParams.PaymentIntentData.CaptureMethod;

public class CheckoutServiceTest {
    private static final FulfilmentInitialisationScope GUEST = new FulfilmentInitialisationScope.Guest();
    private static final FulfilmentInitialisationScope PARTNER = new FulfilmentInitialisationScope.PartnerPublic("organiser-1");
    private MockedStatic<FirebaseService> firebase;
    private MockedStatic<Users> users;
    private MockedStatic<Account> accounts;
    private MockedStatic<Session> stripeSessions;
    private Transaction transaction;
    private DocumentReference eventRef;
    private DocumentReference privateEventRef;
    private DocumentSnapshot snapshot;
    private EventData event;
    private PrivateUserData organiser;
    private Exception commitFailure;
    private List<String> logMessages;
    private Handler logHandler;

    @Before
    @SuppressWarnings("unchecked")
    public void setUp() throws Exception {
        Firestore db = mock(Firestore.class);
        CollectionReference events = mock(CollectionReference.class);
        CollectionReference privateEvents = mock(CollectionReference.class);
        CollectionReference activeUsers = mock(CollectionReference.class);
        DocumentReference activeUsersRef = mock(DocumentReference.class);
        CollectionReference organisers = mock(CollectionReference.class);
        eventRef = mock(DocumentReference.class);
        privateEventRef = mock(DocumentReference.class);
        snapshot = mock(DocumentSnapshot.class);
        transaction = mock(Transaction.class);
        event = availableEvent();
        firebase = mockStatic(FirebaseService.class, CALLS_REAL_METHODS);
        users = mockStatic(Users.class);
        accounts = mockStatic(Account.class);
        stripeSessions = mockStatic(Session.class);
        firebase.when(FirebaseService::getFirestore).thenReturn(db);
        when(db.collection("Events/Active/Public")).thenReturn(events);
        when(events.document("event-1")).thenReturn(eventRef);
        when(db.collection("Events/Active/Private")).thenReturn(privateEvents);
        when(privateEvents.document("event-1")).thenReturn(privateEventRef);
        when(db.collection("Users")).thenReturn(activeUsers);
        when(activeUsers.document("Active")).thenReturn(activeUsersRef);
        when(activeUsersRef.collection("Private")).thenReturn(organisers);
        when(organisers.document("organiser-1")).thenReturn(mock(DocumentReference.class));
        when(transaction.get(eventRef)).thenReturn(ApiFutures.immediateFuture(snapshot));
        when(transaction.get(privateEventRef)).thenReturn(ApiFutures.immediateFuture(snapshot));
        when(snapshot.exists()).thenReturn(true);
        when(snapshot.toObject(EventData.class)).thenReturn(event);
        when(db.runTransaction(any(Transaction.Function.class))).thenAnswer(invocation -> {
            Transaction.Function<?> callback = invocation.getArgument(0);
            try {
                Object result = callback.updateCallback(transaction);
                return commitFailure == null ? ApiFutures.immediateFuture(result) : ApiFutures.immediateFailedFuture(commitFailure);
            } catch (Exception failure) {
                return ApiFutures.immediateFailedFuture(failure);
            }
        });
        organiser = new PrivateUserData();
        organiser.setStripeAccount("acct_test");
        organiser.setStripeAccountActive(true);
        users.when(() -> Users.getPrivateUserDataById("organiser-1", Optional.of(transaction))).thenReturn(organiser);
        Session session = mock(Session.class);
        when(session.getId()).thenReturn("cs_test");
        when(session.getUrl()).thenReturn("https://checkout.test/session");
        stripeSessions.when(() -> Session.create(any(SessionCreateParams.class), any(RequestOptions.class))).thenReturn(session);
        logMessages = new ArrayList<>();
        logHandler = new Handler() {
            @Override
            public void publish(LogRecord record) { logMessages.add(record.getMessage()); }
            @Override
            public void flush() {}
            @Override
            public void close() {}
        };
        Logger.getLogger(CheckoutService.class.getName()).addHandler(logHandler);
    }

    @After
    public void tearDown() {
        Logger.getLogger(CheckoutService.class.getName()).removeHandler(logHandler);
        stripeSessions.close();
        accounts.close();
        users.close();
        firebase.close();
    }

    @Test
    public void rejectsArchivalBetweenInitializationAndReservationWithoutProviderCallsOrWrites() throws Exception {
        when(snapshot.exists()).thenReturn(false);

        assertUnavailableBeforeReservation();
    }

    @Test
    public void rejectsInactiveFlagBeforeReadingOrganiserOrWritingInventory() throws Exception {
        event.setIsActive(false);

        assertUnavailableBeforeReservation();
    }

    @Test
    public void rejectsDeadlineCrossedDuringOrganiserLookupBeforeReservingInventory() throws Exception {
        Instant initialTime = Instant.parse("2026-10-06T09:00:00Z");
        Instant deadline = initialTime.plusSeconds(60);
        Instant afterDeadline = deadline.plusSeconds(1);
        AtomicReference<Instant> currentTime = new AtomicReference<>(initialTime);
        event.setRegistrationDeadline(Timestamp.ofTimeSecondsAndNanos(deadline.getEpochSecond(), 0));
        event.setEndDate(Timestamp.ofTimeSecondsAndNanos(deadline.plusSeconds(3600).getEpochSecond(), 0));

        try (MockedStatic<Instant> clock = mockStatic(Instant.class, CALLS_REAL_METHODS)) {
            clock.when(Instant::now).thenAnswer(invocation -> currentTime.get());
            users.when(() -> Users.getPrivateUserDataById("organiser-1", Optional.of(transaction)))
                    .thenAnswer(invocation -> {
                        currentTime.set(afterDeadline);
                        return organiser;
                    });
            try {
                CheckoutService.createStripeCheckoutSession(request(false), GUEST);
                fail("Expected registration deadline rejection before reservation");
            } catch (CheckoutDateTimeException expected) {
                users.verify(() -> Users.getPrivateUserDataById("organiser-1", Optional.of(transaction)));
                stripeSessions.verifyNoInteractions();
                verify(transaction).get(eventRef);
                verifyNoMoreInteractions(transaction);
            }
        }
    }

    @Test
    public void activeAndLegacyEventsReserveOnTheSameActiveReference() throws Exception {
        for (boolean isPrivate : new boolean[] { false, true }) {
            for (Boolean isActive : new Boolean[] { true, null }) {
                event.setIsActive(isActive);
                event.setIsPrivate(isPrivate);

                assertEquals("cs_test", CheckoutService.createStripeCheckoutSession(request(isPrivate), GUEST).stripeCheckoutSessionId());
                var boundGuest = GUEST.withBookingSnapshot(event, EventTicketTypeService.resolveById(event, "ticket-1"));
                assertEquals("cs_test", CheckoutService.createStripeCheckoutSession(request(isPrivate), boundGuest).stripeCheckoutSessionId());
            }
            DocumentReference expectedRef = isPrivate ? privateEventRef : eventRef;
            verify(transaction, times(4)).get(expectedRef);
            verify(transaction, times(4)).update(expectedRef, Map.of("eventTicketTypes.ticket-1.vacancy", 13));
        }
        stripeSessions.verify(() -> Session.create(any(SessionCreateParams.class), any(RequestOptions.class)), times(8));
    }

    @Test
    public void commitFailureCannotCreateStripeSessionOrLogReservationSuccess() throws Exception {
        commitFailure = new IOException("Firestore commit unavailable");

        try {
            CheckoutService.createStripeCheckoutSession(request(false), GUEST);
            fail("Expected commit failure");
        } catch (IOException expected) {
            assertSame(commitFailure, expected);
        }
        stripeSessions.verifyNoInteractions();
        assertFalse(logMessages.stream().anyMatch(message -> message.startsWith("Reservation committed successfully")));
    }

    @Test
    public void partnerCurrentScopeAndCanonicalTicketChangesRejectBeforeOrganiserProviderOrWrites() throws Exception {
        List<Consumer<EventData>> invalid = List.of(
                current -> current.setOrganiserId("different-organiser"),
                current -> current.setIsPrivate(true),
                current -> current.setIsPrivate(null),
                current -> current.setIsActive(false),
                current -> current.setIsActive(null),
                current -> current.getEventTicketTypes().get("ticket-1").setId("other-ticket"),
                current -> current.getEventTicketTypes().get("ticket-1").setVacancy(null));
        for (Consumer<EventData> mutation : invalid) {
            event = availableEvent();
            mutation.accept(event);
            when(snapshot.toObject(EventData.class)).thenReturn(event);
            try {
                CheckoutService.createStripeCheckoutSession(request(false), PARTNER);
                fail("Expected unavailable partner event");
            } catch (NotFoundException expected) {
                assertEquals("Event is not available", expected.getMessage());
            }
        }
        users.verifyNoInteractions();
        accounts.verifyNoInteractions();
        stripeSessions.verifyNoInteractions();
        verify(transaction, times(invalid.size())).get(eventRef);
        verifyNoMoreInteractions(transaction);
    }

    @Test
    public void partnerCurrentPaidProviderAndQuantityRejectBeforeOrganiserOrWrites() throws Exception {
        for (Consumer<EventData> mutation : List.<Consumer<EventData>>of(
                current -> current.setSupportedPaymentProviders(List.of()),
                current -> current.setSupportedPaymentProviders(List.of(PaymentProvider.PYNG)),
                current -> current.setMaxTicketsPerTransaction(0),
                current -> current.setPaymentsActive(false),
                current -> current.getEventTicketTypes().get("ticket-1").setPrice(49))) {
            event = availableEvent();
            mutation.accept(event);
            when(snapshot.toObject(EventData.class)).thenReturn(event);
            try {
                CheckoutService.createStripeCheckoutSession(request(false), PARTNER);
                fail("Expected current booking policy rejection");
            } catch (IllegalArgumentException expected) {
            }
        }
        users.verifyNoInteractions();
        accounts.verifyNoInteractions();
        stripeSessions.verifyNoInteractions();
        verify(transaction, times(5)).get(eventRef);
        verifyNoMoreInteractions(transaction);
    }

    @Test
    public void bookingApprovalChangeRejectsBothCaptureModesBeforeOrganiserOrWrites() throws Exception {
        for (FulfilmentInitialisationScope initialScope : List.of(PARTNER, GUEST)) {
            for (CaptureMethod capture : List.of(CaptureMethod.AUTOMATIC, CaptureMethod.MANUAL)) {
                event.setBookingApprovalEnabled(capture == CaptureMethod.AUTOMATIC);
                var scope = initialScope.withBookingSnapshot(event, EventTicketTypeService.resolveById(event, "ticket-1"));
                try {
                    StripeService.getStripeCheckoutFromEventId(request(false, capture), scope);
                    fail("Expected changed approval policy rejection");
                } catch (IllegalArgumentException expected) {
                }
            }
        }
        users.verifyNoInteractions();
        accounts.verifyNoInteractions();
        stripeSessions.verifyNoInteractions();
        verify(transaction, times(4)).get(eventRef);
        verifyNoMoreInteractions(transaction);
        event.setBookingApprovalEnabled(true);
        var boundGuest = GUEST.withBookingSnapshot(event, EventTicketTypeService.resolveById(event, "ticket-1"));
        assertEquals("cs_test", StripeService.getStripeCheckoutFromEventId(
                request(false, CaptureMethod.MANUAL), boundGuest).stripeCheckoutSessionId());
        stripeSessions.verify(() -> Session.create(any(SessionCreateParams.class), any(RequestOptions.class)));
    }

    @Test
    public void bookingTicketWorkflowChangesRejectBeforeOrganiserOrWrites() throws Exception {
        List<Consumer<EventData>> changes = List.of(
                current -> current.getEventTicketTypes().get("ticket-1").setFormId("new-form"),
                current -> current.setFormId("new-event-form"),
                current -> current.getEventTicketTypes().get("ticket-1").setPrice(2000),
                current -> current.getEventTicketTypes().get("ticket-1").setName("New ticket name"));
        for (FulfilmentInitialisationScope initialScope : List.of(PARTNER, GUEST)) {
            for (Consumer<EventData> change : changes) {
                event = availableEvent();
                var scope = initialScope.withBookingSnapshot(
                        event, EventTicketTypeService.resolveById(event, "ticket-1"));
                change.accept(event);
                when(snapshot.toObject(EventData.class)).thenReturn(event);
                try {
                    StripeService.getStripeCheckoutFromEventId(request(false), scope);
                    fail("Expected changed ticket workflow rejection");
                } catch (IllegalArgumentException expected) {
                }
            }
        }
        users.verifyNoInteractions();
        accounts.verifyNoInteractions();
        stripeSessions.verifyNoInteractions();
        verify(transaction, times(changes.size() * 2)).get(eventRef);
        verifyNoMoreInteractions(transaction);
    }

    @Test
    @SuppressWarnings("unchecked")
    public void partnerFreeBookingRetainsStripePrerequisitesAndPublicReservationAcrossTransactionRetry() throws Exception {
        Instant initialTime = Instant.parse("2026-10-18T00:00:00Z");
        Instant deadline = initialTime.plusSeconds(60);
        AtomicReference<Instant> currentTime = new AtomicReference<>(initialTime);
        event.setRegistrationDeadline(Timestamp.ofTimeSecondsAndNanos(deadline.getEpochSecond(), 0));
        event.getEventTicketTypes().get("ticket-1").setPrice(0);
        event.setFormId("current-form");
        event.setSupportedPaymentProviders(List.of());
        when(FirebaseService.getFirestore().runTransaction(any(Transaction.Function.class))).thenAnswer(invocation -> {
            Transaction.Function<?> callback = invocation.getArgument(0);
            callback.updateCallback(transaction);
            currentTime.set(deadline.plusSeconds(1));
            return ApiFutures.immediateFuture(callback.updateCallback(transaction));
        });
        try (MockedStatic<Instant> clock = mockStatic(Instant.class, CALLS_REAL_METHODS)) {
            clock.when(Instant::now).thenAnswer(invocation -> currentTime.get());
            for (CaptureMethod capture : List.of(CaptureMethod.AUTOMATIC, CaptureMethod.MANUAL)) {
                currentTime.set(initialTime);
                event.setBookingApprovalEnabled(capture == CaptureMethod.MANUAL);
                var scope = ((FulfilmentInitialisationScope.PartnerPublic) PARTNER).withBookingSnapshot(
                        event, EventTicketTypeService.resolveById(event, "ticket-1"));
                assertEquals("cs_test", CheckoutService.createStripeCheckoutSession(request(false, capture), scope).stripeCheckoutSessionId());
            }
        }
        users.verify(() -> Users.getPrivateUserDataById("organiser-1", Optional.of(transaction)), times(4));
        stripeSessions.verify(() -> Session.create(any(SessionCreateParams.class), any(RequestOptions.class)), times(2));
        verify(transaction, times(4)).get(eventRef);
        verify(transaction, times(4)).update(eventRef, Map.of("eventTicketTypes.ticket-1.vacancy", 13));
        verifyNoMoreInteractions(transaction);
    }

    @Test
    public void appliesPromoDiscountToStripeUnitAmountDescriptionAndFees() throws Exception {
        event.setStripeFeeToCustomer(true);
        event.getEventTicketTypes().get("ticket-1").setPrice(2000);
        event.setEventPromos(Map.of("ticket-1", List.of(new EventPromo("promo-group"))));
        GroupDealPromo promo = new GroupDealPromo("organiser-1", "Buy 2 Save $5", PromoAmountType.FLAT, 500, 2);

        CreateStripeCheckoutSessionRequest req = new CreateStripeCheckoutSessionRequest(
                "event-1", false, 2, "https://example.test/cancel", "https://example.test/success",
                "fulfilment-1", "end-1", CaptureMethod.AUTOMATIC, "ticket-1", null);

        try (MockedStatic<PromoRepository> promos = mockStatic(PromoRepository.class)) {
            promos.when(() -> PromoRepository.findActiveById("promo-group", transaction))
                    .thenReturn(Optional.of(promo));

            CheckoutService.createStripeCheckoutSession(req, GUEST);

            ArgumentCaptor<SessionCreateParams> paramsCaptor = ArgumentCaptor.forClass(SessionCreateParams.class);
            stripeSessions.verify(() -> Session.create(paramsCaptor.capture(), any(RequestOptions.class)));
            SessionCreateParams params = paramsCaptor.getValue();
            // 2 * 2000 - 500 = 3500 total -> 1750 per ticket.
            assertEquals(Long.valueOf(1750L), params.getLineItems().get(0).getPriceData().getUnitAmount());
            assertEquals("Buy 2 Save $5", params.getLineItems().get(0).getPriceData().getProductData().getDescription());
            assertEquals(Long.valueOf(PricingService.calculateSportsHubFee(3500L, "organiser-1")),
                    params.getPaymentIntentData().getApplicationFeeAmount());
            assertEquals(Long.valueOf(PricingService.calculateStripeFee(3500L, "organiser-1")),
                    params.getShippingOptions().get(0).getShippingRateData().getFixedAmount().getAmount());
        }
    }

    @Test
    public void skipsStripeSurchargeWhenPromoDiscountsTotalToZero() throws Exception {
        event.setStripeFeeToCustomer(true);
        event.getEventTicketTypes().get("ticket-1").setPrice(1000);
        event.setEventPromos(Map.of("ticket-1", List.of(new EventPromo("promo-free"))));
        Timestamp endsAt = Timestamp.ofTimeSecondsAndNanos(Instant.now().plusSeconds(3600).getEpochSecond(), 0);
        EarlyBirdPromo promo = new EarlyBirdPromo("organiser-1", "Free Pass", PromoAmountType.PERCENT, 100, endsAt);

        try (MockedStatic<PromoRepository> promos = mockStatic(PromoRepository.class)) {
            promos.when(() -> PromoRepository.findActiveById("promo-free", transaction))
                    .thenReturn(Optional.of(promo));

            CheckoutService.createStripeCheckoutSession(request(false), GUEST);

            ArgumentCaptor<SessionCreateParams> paramsCaptor = ArgumentCaptor.forClass(SessionCreateParams.class);
            stripeSessions.verify(() -> Session.create(paramsCaptor.capture(), any(RequestOptions.class)));
            SessionCreateParams params = paramsCaptor.getValue();
            assertEquals(Long.valueOf(0L), params.getLineItems().get(0).getPriceData().getUnitAmount());
            assertEquals(Long.valueOf(0L), params.getPaymentIntentData().getApplicationFeeAmount());
            assertEquals(null, params.getShippingOptions());
        }
    }

    @Test
    public void usesFulfilmentSessionStartTimeForEarlyBirdPricing() throws Exception {
        event.getEventTicketTypes().get("ticket-1").setPrice(2000);
        event.setEventPromos(Map.of("ticket-1", List.of(new EventPromo("promo-eb"))));
        // Early bird ended in the past relative to Instant.now(), but was active at sessionStartTime.
        Instant sessionStart = Instant.now().minusSeconds(120);
        Timestamp endsAt = Timestamp.ofTimeSecondsAndNanos(sessionStart.plusSeconds(60).getEpochSecond(), 0);
        EarlyBirdPromo promo = new EarlyBirdPromo("organiser-1", "Early Bird", PromoAmountType.FLAT, 400, endsAt);
        CreateStripeCheckoutSessionRequest req = new CreateStripeCheckoutSessionRequest(
                "event-1", false, 1, "https://example.test/cancel", "https://example.test/success",
                "fulfilment-1", "end-1", CaptureMethod.AUTOMATIC, "ticket-1",
                Timestamp.ofTimeSecondsAndNanos(sessionStart.getEpochSecond(), 0));

        try (MockedStatic<PromoRepository> promos = mockStatic(PromoRepository.class)) {
            promos.when(() -> PromoRepository.findActiveById("promo-eb", transaction))
                    .thenReturn(Optional.of(promo));

            CheckoutService.createStripeCheckoutSession(req, GUEST);

            ArgumentCaptor<SessionCreateParams> paramsCaptor = ArgumentCaptor.forClass(SessionCreateParams.class);
            stripeSessions.verify(() -> Session.create(paramsCaptor.capture(), any(RequestOptions.class)));
            assertEquals(Long.valueOf(1600L), paramsCaptor.getValue().getLineItems().get(0).getPriceData().getUnitAmount());
        }
    }

    private void assertUnavailableBeforeReservation() throws Exception {
        try {
            CheckoutService.createStripeCheckoutSession(request(false), GUEST);
            fail("Expected unavailable event rejection");
        } catch (CheckoutDateTimeException expected) {
            users.verifyNoInteractions();
            accounts.verifyNoInteractions();
            stripeSessions.verifyNoInteractions();
            verify(transaction).get(eventRef);
            verifyNoMoreInteractions(transaction);
        }
    }

    private static CreateStripeCheckoutSessionRequest request(boolean isPrivate) {
        return request(isPrivate, CaptureMethod.AUTOMATIC);
    }

    private static CreateStripeCheckoutSessionRequest request(boolean isPrivate, CaptureMethod capture) {
        return new CreateStripeCheckoutSessionRequest("event-1", isPrivate, 1, "https://example.test/cancel",
                "https://example.test/success", "fulfilment-1", "end-1", capture, "ticket-1");
    }

    private static EventData availableEvent() {
        EventTicketType ticket = new EventTicketType();
        ticket.setId("ticket-1");
        ticket.setName("General Admission");
        ticket.setPrice(1350);
        ticket.setCapacity(14);
        ticket.setVacancy(14);
        EventData event = new EventData();
        event.setEventId("event-1");
        event.setOrganiserId("organiser-1");
        event.setIsActive(true);
        event.setIsPrivate(false);
        event.setPaymentsActive(true);
        event.setEndDate(Timestamp.ofTimeSecondsAndNanos(Instant.now().plusSeconds(3600).getEpochSecond(), 0));
        event.setRegistrationDeadline(event.getEndDate());
        event.setEventTicketTypes(Map.of("ticket-1", ticket));
        return event;
    }
}
