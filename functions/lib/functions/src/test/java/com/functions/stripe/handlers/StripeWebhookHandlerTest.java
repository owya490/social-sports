package com.functions.stripe.handlers;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import org.junit.Test;

import com.functions.fulfilment.services.StripeCheckoutCompletion;
import com.functions.global.handlers.Global;
import com.functions.stripe.services.StripeService;
import com.stripe.model.Event;
import com.stripe.model.EventDataObjectDeserializer;
import com.stripe.model.checkout.Session;

public class StripeWebhookHandlerTest {
    @Test
    public void retriesFailedPublicationAndAcknowledgesSuccess() throws Exception {
        Event event = mock(Event.class);
        EventDataObjectDeserializer data = mock(EventDataObjectDeserializer.class);
        when(event.getDataObjectDeserializer()).thenReturn(data);
        when(data.getRawJson()).thenReturn("{\"id\":\"cs_1\"}");
        when(event.getAccount()).thenReturn("acct");
        Session checkout = new Session();
        try (var stripe = mockStatic(StripeService.class);
                var completion = mockStatic(StripeCheckoutCompletion.class);
                var global = mockStatic(Global.class)) {
            stripe.when(() -> StripeService.retrieveCheckout("cs_1", "acct")).thenReturn(checkout);
            completion.when(() -> StripeCheckoutCompletion.settle(checkout, "acct"))
                    .thenThrow(new IllegalStateException("Publish failed")).thenAnswer(invocation -> null);
            assertFalse(StripeWebhookHandler.handleCheckout("request", event));
            assertTrue(StripeWebhookHandler.handleCheckout("retry", event));
        }
    }
}
