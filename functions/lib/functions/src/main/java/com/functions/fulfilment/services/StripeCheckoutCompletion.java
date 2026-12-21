package com.functions.fulfilment.services;

import java.util.Objects;

import com.functions.events.models.EventMetadata;
import com.functions.events.repositories.EventsRepository;
import com.functions.fulfilment.models.fulfilmentSession.BookingApprovalFulfilmentSession;
import com.functions.fulfilment.models.fulfilmentSession.FulfilmentSession;
import com.functions.fulfilment.models.fulfilmentSession.FulfilmentSessionStatus;
import com.functions.fulfilment.models.fulfilmentSession.StripeFulfilmentSession;
import com.functions.fulfilment.models.fulfilmentSession.StripeMetadata;
import com.functions.fulfilment.repositories.FulfilmentSessionRepository;
import com.functions.stripe.config.StripeConfig;
import com.functions.stripe.config.StripeCustomFieldKeys;
import com.functions.stripe.models.SessionMetadata;
import com.stripe.model.LineItemCollection;
import com.stripe.model.PaymentIntent;
import com.stripe.model.checkout.Session;

public final class StripeCheckoutCompletion {
    private StripeCheckoutCompletion() {
    }

    public static void settle(Session checkout, String account) throws Exception {
        SessionMetadata metadata = SessionMetadata.fromStripeMetadata(checkout.getMetadata());
        String id = metadata.getFulfilmentSessionId();
        FulfilmentSession stored = FulfilmentSessionRepository.getFulfilmentSessionOrArchived(id).orElse(null);
        // Stripe can redeliver a checkout that predates session archival.
        if (stored == null && EventsRepository.getEventMetadataById(metadata.getEventId())
                .map(EventMetadata::getCompletedStripeCheckoutSessionIds)
                .filter(ids -> ids.contains(checkout.getId())).isPresent()) {
            return;
        }
        if (!(stored instanceof StripeFulfilmentSession session)) {
            throw new IllegalStateException("Missing Stripe fulfilment session " + id);
        }
        validateCheckout(session, metadata, checkout, account);
        if (Boolean.TRUE.equals(session.getIsFulfilmentSessionCrystalised())) {
            return;
        }

        switch (checkout.getStatus()) {
            case "expired" -> session.setStatus(FulfilmentSessionStatus.EXPIRED);
            case "complete" -> complete(session, checkout);
            default -> throw new IllegalStateException("Checkout has not finished: " + checkout.getId());
        }
        session.setIsFulfilmentSessionCrystalised(true);
        FulfilmentSessionPublisher.publish(session);
        FulfilmentSessionRepository.updateStripeSettlement(session);
    }

    private static void validateCheckout(StripeFulfilmentSession session, SessionMetadata metadata,
            Session checkout, String account) {
        var credentials = FulfilmentService.findStripeCheckoutCredentials(session)
                .orElseThrow(() -> new IllegalStateException("Missing Stripe IDs for session " + session.getId()));
        if (!credentials.checkoutSessionId().equals(checkout.getId())
                || !credentials.stripeAccountId().equals(account)
                || !metadata.getEventId().equals(session.getEventData().getEventId())
                || !metadata.getIsPrivate().equals(Boolean.TRUE.equals(session.getEventData().getIsPrivate()))
                || !metadata.getEventTicketTypeId().equals(session.getEventTicketTypeId())
                || !metadata.getEndFulfilmentEntityId().equals(FulfilmentSessionTicketWriter.endEntityId(session))
                || !session.getId().equals(metadata.getFulfilmentSessionId())) {
            throw new IllegalStateException("Stripe checkout does not match fulfilment session " + session.getId());
        }
        LineItemCollection items = checkout.getLineItems();
        if (items == null || items.getData() == null || items.getData().size() != 1
                || Boolean.TRUE.equals(items.getHasMore()) || session.getNumTickets() == null
                || session.getNumTickets() <= 0
                || !Objects.equals(items.getData().get(0).getQuantity(), session.getNumTickets().longValue())) {
            throw new IllegalStateException("Unexpected line items for session " + session.getId());
        }
    }

    private static void complete(StripeFulfilmentSession session, Session checkout) {
        Session.TotalDetails totals = checkout.getTotalDetails();
        long shipping = totals == null || totals.getAmountShipping() == null ? 0L : totals.getAmountShipping();
        long coupon = totals == null || totals.getAmountDiscount() == null ? 0L : totals.getAmountDiscount();
        long promo = session.getDiscount() == null ? 0L : session.getDiscount();
        long expected = session.getPrice().longValue() * session.getNumTickets() - promo - coupon + shipping;
        if (!Objects.equals(checkout.getAmountTotal(), expected)
                || !StripeConfig.CURRENCY.equalsIgnoreCase(checkout.getCurrency())) {
            throw new IllegalStateException("Unexpected Stripe total for session " + session.getId());
        }

        PaymentIntent intent = checkout.getPaymentIntentObject();
        if (expected != 0 || checkout.getPaymentIntent() != null) {
            if (intent == null || intent.getCaptureMethod() == null || intent.getId() == null) {
                throw new IllegalStateException("Missing payment intent for checkout " + checkout.getId());
            }
            boolean manual = "manual".equals(intent.getCaptureMethod());
            if (manual != (session instanceof BookingApprovalFulfilmentSession)) {
                throw new IllegalStateException("Unexpected capture method for checkout " + checkout.getId());
            }
            if (manual && "canceled".equals(intent.getStatus())) {
                session.setStatus(FulfilmentSessionStatus.EXPIRED);
                return;
            }
            String requiredStatus = manual ? "requires_capture" : "succeeded";
            if (!requiredStatus.equals(intent.getStatus())) {
                throw new IllegalStateException("Payment is not ready for checkout " + checkout.getId());
            }
        } else if (!"no_payment_required".equals(checkout.getPaymentStatus())
                && !"paid".equals(checkout.getPaymentStatus())) {
            throw new IllegalStateException("Unpaid checkout " + checkout.getId());
        }

        String email = checkout.getCustomerDetails() == null ? null : checkout.getCustomerDetails().getEmail();
        if (email == null || email.isBlank()) {
            throw new IllegalStateException("Missing purchaser email for checkout " + checkout.getId());
        }
        session.setPurchaserEmail(email.trim());
        session.setPurchaserName(customField(checkout, StripeCustomFieldKeys.ATTENDEE_FULL_NAME));
        session.setStripeMetadata(StripeMetadata.builder()
                .paymentIntentId(intent == null ? null : intent.getId())
                .captureMethod(intent == null ? null : intent.getCaptureMethod())
                .phoneNumber(customField(checkout, StripeCustomFieldKeys.ATTENDEE_PHONE))
                .shippingCents(shipping)
                .discountCents(coupon)
                .build());
        session.setStatus(FulfilmentSessionStatus.COMPLETED);
    }

    private static String customField(Session checkout, String key) {
        if (checkout.getCustomFields() == null) {
            throw new IllegalStateException("Missing purchaser details for checkout " + checkout.getId());
        }
        return checkout.getCustomFields().stream()
                .filter(field -> key.equals(field.getKey()) && field.getText() != null)
                .map(field -> field.getText().getValue())
                .filter(value -> value != null && !value.isBlank())
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Missing " + key + " for checkout " + checkout.getId()))
                .trim();
    }
}
