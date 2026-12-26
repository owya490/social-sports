package com.functions.fulfilment.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

import com.functions.emails.EmailService;
import com.functions.fulfilment.models.fulfilmentSession.FulfilmentSession;
import com.functions.fulfilment.models.fulfilmentSession.FulfilmentSessionStatus;
import com.functions.fulfilment.models.fulfilmentSession.StripeFulfilmentSession;
import com.functions.fulfilment.repositories.FulfilmentSessionRepository;
import com.stripe.model.checkout.Session;
import com.stripe.net.ApiResource;

public class StripeCheckoutCompletionTest {
    private final List<String> messages = new ArrayList<>();
    private MockedStatic<FulfilmentSessionRepository> sessions;
    private Session checkout;

    @Before
    public void setUp() throws Exception {
        sessions = mockStatic(FulfilmentSessionRepository.class);
        FulfilmentSessionPublisher.transport = messages::add;
        checkout = ApiResource.GSON.fromJson("""
                {
                  "id":"cs", "status":"complete", "currency":"aud", "amount_total":3420,
                  "payment_status":"paid",
                  "payment_intent":{"id":"pi","capture_method":"automatic","status":"succeeded"},
                  "metadata":{"fulfilmentSessionId":"fs","eventId":"event","isPrivate":"false",
                              "eventTicketTypeId":"general","endFulfilmentEntityId":"end"},
                  "customer_details":{"email":"ada@example.com"},
                  "custom_fields":[{"key":"attendeeFullName","text":{"value":"Ada"}},
                                   {"key":"attendeePhone","text":{"value":"0400000000"}}],
                  "total_details":{"amount_shipping":20,"amount_discount":100},
                  "line_items":{"data":[{"quantity":2}]}
                }
                """, Session.class);
        storeSession("CHECKOUT", "STRIPE", 500);
    }

    private void storeSession(String type, String entity, int promo) throws Exception {
        FulfilmentSession session = FulfilmentSession.fromJson("""
                {
                  "id":"fs", "type":"%s", "numTickets":2, "price":2000, "discount":%d,
                  "eventData":{"eventId":"event","isPrivate":false}, "eventTicketTypeId":"general",
                  "fulfilmentEntityIds":["payment","end"],
                  "fulfilmentEntityMap":{"payment":{"type":"%s","stripeCheckoutSessionId":"cs",
                         "stripeAccountId":"acct"},"end":{"type":"END"}}
                }
                """.formatted(type, promo, entity));
        sessions.when(() -> FulfilmentSessionRepository.getFulfilmentSessionOrArchived("fs"))
                .thenReturn(Optional.of(session));
    }

    @After
    public void tearDown() {
        FulfilmentSessionPublisher.resetTransport();
        sessions.close();
    }

    @Test
    public void repeatDeliveryPublishesOnceAndKeepsDiscountsSeparate() throws Exception {
        StripeCheckoutCompletion.settle(checkout, "acct");
        StripeCheckoutCompletion.settle(checkout, "acct");
        assertEquals(1, messages.size());
        StripeFulfilmentSession session = (StripeFulfilmentSession) FulfilmentSession.fromJson(messages.get(0));
        assertEquals(FulfilmentSessionStatus.COMPLETED, session.getStatus());
        assertTrue(session.getIsFulfilmentSessionCrystalised());
        assertEquals("fs", session.getId());
        assertEquals("Ada", session.getPurchaserName());
        assertEquals("ada@example.com", session.getPurchaserEmail());
        assertEquals(500, session.getDiscount().intValue());
        assertEquals(100L, session.getStripeMetadata().getDiscountCents());
        assertEquals(20L, session.getStripeMetadata().getShippingCents());
        assertEquals("pi", session.getStripeMetadata().getPaymentIntentId());
        sessions.verify(() -> FulfilmentSessionRepository.updateStripeSettlement(any()));
    }

    @Test
    public void freeCheckoutNeedsNoPaymentIntent() throws Exception {
        storeSession("CHECKOUT", "STRIPE", 4000);
        checkout.setPaymentIntent(null);
        checkout.setTotalDetails(null);
        checkout.setAmountTotal(0L);
        checkout.setPaymentStatus("no_payment_required");
        StripeCheckoutCompletion.settle(checkout, "acct");
        var session = (StripeFulfilmentSession) FulfilmentSession.fromJson(messages.get(0));
        assertEquals(FulfilmentSessionStatus.COMPLETED, session.getStatus());
        assertNull(session.getStripeMetadata().getPaymentIntentId());
    }

    @Test
    public void manualCaptureSendsOnlyPendingEmails() throws Exception {
        storeSession("BOOKING_APPROVAL", "DELAYED_STRIPE", 500);
        checkout.getPaymentIntentObject().setCaptureMethod("manual");
        checkout.getPaymentIntentObject().setStatus("requires_capture");
        StripeCheckoutCompletion.settle(checkout, "acct");
        try (var writer = mockStatic(FulfilmentSessionTicketWriter.class);
                var emails = mockStatic(EmailService.class)) {
            writer.when(() -> FulfilmentSessionTicketWriter.createTicketsAndOrder(any())).thenReturn("order", null);
            var processor = new ProcessFulfilmentSessionService();
            processor.process(messages.get(0));
            processor.process(messages.get(0));
            emails.verify(() -> EmailService.sendBookingPendingEmail(
                    "event", "Public", "ada@example.com", "Ada", "order"));
            emails.verify(() -> EmailService.sendOrganiserPendingBookingEmail("event", "Public", "Ada", "order"));
            emails.verifyNoMoreInteractions();
        }
    }

    @Test
    public void canceledAuthorizationReleasesReservationWithoutCreatingPendingOrder() throws Exception {
        storeSession("BOOKING_APPROVAL", "DELAYED_STRIPE", 500);
        checkout.getPaymentIntentObject().setCaptureMethod("manual");
        checkout.getPaymentIntentObject().setStatus("canceled");
        StripeCheckoutCompletion.settle(checkout, "acct");
        assertEquals(FulfilmentSessionStatus.EXPIRED, FulfilmentSession.fromJson(messages.get(0)).getStatus());
    }

    @Test
    public void expiryNeedsNoPurchaser() throws Exception {
        checkout.setStatus("expired");
        checkout.setCustomerDetails(null);
        StripeCheckoutCompletion.settle(checkout, "acct");
        assertEquals(FulfilmentSessionStatus.EXPIRED, FulfilmentSession.fromJson(messages.get(0)).getStatus());
    }

    @Test(expected = IllegalStateException.class)
    public void refusesWrongAccount() throws Exception {
        StripeCheckoutCompletion.settle(checkout, "other");
    }

    @Test(expected = IllegalStateException.class)
    public void refusesWrongTotal() throws Exception {
        checkout.setAmountTotal(2920L);
        StripeCheckoutCompletion.settle(checkout, "acct");
    }

    @Test(expected = IllegalStateException.class)
    public void refusesUnsettledPayment() throws Exception {
        checkout.getPaymentIntentObject().setStatus("processing");
        StripeCheckoutCompletion.settle(checkout, "acct");
    }

    @Test(expected = IllegalStateException.class)
    public void publicationFailureLeavesStoredSessionUnsettled() throws Exception {
        FulfilmentSessionPublisher.transport = json -> { throw new IllegalStateException("publish failed"); };
        try {
            StripeCheckoutCompletion.settle(checkout, "acct");
        } finally {
            sessions.verify(() -> FulfilmentSessionRepository.updateStripeSettlement(any()), never());
        }
    }
}
