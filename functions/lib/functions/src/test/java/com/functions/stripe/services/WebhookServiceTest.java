package com.functions.stripe.services;

import static org.junit.Assert.assertFalse;
import static org.mockito.Mockito.mockStatic;

import java.util.Optional;

import org.junit.Test;

import com.functions.fulfilment.models.fulfilmentSession.BookingApprovalFulfilmentSession;
import com.functions.fulfilment.repositories.FulfilmentSessionRepository;
import com.functions.tickets.repositories.OrdersRepository;

public class WebhookServiceTest {
    @Test
    public void cancellationRetriesUntilCheckoutIsArchived() throws Exception {
        try (var sessions = mockStatic(FulfilmentSessionRepository.class);
                var orders = mockStatic(OrdersRepository.class)) {
            sessions.when(() -> FulfilmentSessionRepository.getFulfilmentSession("fs", Optional.empty()))
                    .thenReturn(Optional.of(BookingApprovalFulfilmentSession.builder().build()));
            assertFalse(WebhookService.fulfilmentWorkflowOnPaymentIntentCanceled("pi", "fs"));
            orders.verifyNoInteractions();
        }
    }
}
