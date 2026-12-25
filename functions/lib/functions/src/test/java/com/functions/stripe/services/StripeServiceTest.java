package com.functions.stripe.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import com.stripe.exception.InvalidRequestException;
import com.stripe.model.PaymentIntent;
import com.stripe.model.Refund;
import com.stripe.net.RequestOptions;
import com.stripe.param.PaymentIntentCancelParams;
import com.stripe.param.RefundCreateParams;

public class StripeServiceTest {
    private MockedStatic<PaymentIntent> paymentIntents;
    private MockedStatic<Refund> refunds;
    private PaymentIntent paymentIntent;

    @Before
    public void setUp() {
        paymentIntent = mock(PaymentIntent.class);
        paymentIntents = mockStatic(PaymentIntent.class);
        paymentIntents.when(() -> PaymentIntent.retrieve(eq("pi_1"), any(RequestOptions.class)))
                .thenReturn(paymentIntent);
        refunds = mockStatic(Refund.class);
    }

    @After
    public void tearDown() {
        refunds.close();
        paymentIntents.close();
    }

    @Test
    public void returnPaymentRefundsCapturedPaymentAndFeeOnOrganiserAccount() throws Exception {
        when(paymentIntent.getStatus()).thenReturn("succeeded");
        when(paymentIntent.getApplicationFeeAmount()).thenReturn(20L);
        stubRefund("succeeded");

        StripeService.returnPayment("pi_1", "acct_1");

        RefundCreateParams params = refundParams();
        assertEquals("pi_1", params.getPaymentIntent());
        assertNull(params.getAmount());
        assertTrue(params.getRefundApplicationFee());
    }

    @Test
    public void returnPaymentLeavesOutFeeRefundWhenThereIsNoFee() throws Exception {
        when(paymentIntent.getStatus()).thenReturn("succeeded");
        when(paymentIntent.getApplicationFeeAmount()).thenReturn(null);
        stubRefund("succeeded");

        StripeService.returnPayment("pi_1", "acct_1");

        assertNull(refundParams().getRefundApplicationFee());
    }

    @Test
    public void returnPaymentReleasesHoldWithoutRefund() throws Exception {
        when(paymentIntent.getStatus()).thenReturn("requires_capture");
        when(paymentIntent.cancel(any(PaymentIntentCancelParams.class), any(RequestOptions.class)))
                .thenReturn(paymentIntent);

        StripeService.returnPayment("pi_1", "acct_1");

        verify(paymentIntent).cancel(any(PaymentIntentCancelParams.class), any(RequestOptions.class));
        refunds.verifyNoInteractions();
    }

    @Test
    public void returnPaymentAcceptsMoneyThatWasAlreadyReturned() throws Exception {
        when(paymentIntent.getStatus()).thenReturn("canceled");
        StripeService.returnPayment("pi_1", "acct_1");
        verify(paymentIntent, never()).cancel(any(PaymentIntentCancelParams.class), any(RequestOptions.class));
        refunds.verifyNoInteractions();

        refunds.when(() -> Refund.create(any(RefundCreateParams.class), any(RequestOptions.class)))
                .thenThrow(stripeError("charge_already_refunded"));
        when(paymentIntent.getStatus()).thenReturn("succeeded");
        StripeService.returnPayment("pi_1", "acct_1");
    }

    @Test(expected = InvalidRequestException.class)
    public void returnPaymentThrowsWhenStripeRefusesTheRefund() throws Exception {
        when(paymentIntent.getStatus()).thenReturn("succeeded");
        refunds.when(() -> Refund.create(any(RefundCreateParams.class), any(RequestOptions.class)))
                .thenThrow(stripeError("charge_disputed"));

        StripeService.returnPayment("pi_1", "acct_1");
    }

    @Test(expected = IllegalStateException.class)
    public void returnPaymentThrowsWhenTheRefundFails() throws Exception {
        when(paymentIntent.getStatus()).thenReturn("succeeded");
        stubRefund("failed");

        StripeService.returnPayment("pi_1", "acct_1");
    }

    private void stubRefund(String status) {
        Refund refund = mock(Refund.class);
        when(refund.getStatus()).thenReturn(status);
        refunds.when(() -> Refund.create(any(RefundCreateParams.class), any(RequestOptions.class)))
                .thenReturn(refund);
    }

    private RefundCreateParams refundParams() {
        ArgumentCaptor<RefundCreateParams> params = ArgumentCaptor.forClass(RefundCreateParams.class);
        ArgumentCaptor<RequestOptions> options = ArgumentCaptor.forClass(RequestOptions.class);
        refunds.verify(() -> Refund.create(params.capture(), options.capture()));
        assertEquals("acct_1", options.getValue().getStripeAccount());
        return params.getValue();
    }

    private static InvalidRequestException stripeError(String code) {
        return new InvalidRequestException("refused", null, "req_1", code, 400, null);
    }
}
