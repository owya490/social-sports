package com.functions.pricing.services;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import javax.annotation.Nullable;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.functions.events.models.EventData;
import com.functions.events.models.ResolvedEventTicketType;
import com.functions.pricing.models.PriceQuote;
import com.functions.pricing.promo.models.Promo;
import com.functions.pricing.promo.services.PromoService;
import com.functions.stripe.services.StripeService;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.Transaction;

public class PricingService {
    private static final Logger logger = LoggerFactory.getLogger(PricingService.class);

    private static final int SPORTSHUB_FEE_BPS = 100;
    private static final String ANU_BADMINTON_ID = "IMeDGvNIZ1c74R0Hq2rrlemPaGl1";
    private static final int ANU_BADMINTON_FEE_BPS = 50;
    private static final int STRIPE_FIXED_FEE_CENTS = 30;
    private static final int STRIPE_FEE_BPS = 165;

    private static final Set<String> SPORTSHUB_FEE_EXEMPT_ACCOUNTS = Set.of(
            "KOy7g8V970QGRW0dlJdrf6zSmiV2", // Going Global Volleyball Club
            "lF3ubYlMvdSpg9XR9J75PESF4Y32", // Sydney Thunder Volleyball
            "98PJNSoCmNU5zslxa1wIdZ3mPdf2", // Sydney Grass Volleyball
            "Pvwt23x0JrdlzomKHnJYcy3tJ8z2", // Raptors Volleyball Club
            "qfsJZjCeWtWb0RZzl7kNK2Mh1Xx1"  // Japan Volleyball AU Club
    );

    private static int sportsHubFeeBps(String organiserId) {
        if (organiserId != null && SPORTSHUB_FEE_EXEMPT_ACCOUNTS.contains(organiserId)) {
            return 0;
        }
        return ANU_BADMINTON_ID.equals(organiserId) ? ANU_BADMINTON_FEE_BPS : SPORTSHUB_FEE_BPS;
    }

    private static long percentageFee(long priceInCents, int basisPoints) {
        return (long) Math.ceil(priceInCents * basisPoints / 10_000.0);
    }

    public static long calculateStripeFee(long priceInCents, String organiserId) {
        int combinedBps = STRIPE_FEE_BPS + sportsHubFeeBps(organiserId);
        long fee = STRIPE_FIXED_FEE_CENTS + percentageFee(priceInCents, combinedBps);
        logger.info("Organiser {} has a combined rate of {} basis points. Total fee is {} cents",
                organiserId, combinedBps, fee);
        return fee;
    }

    public static long calculateSportsHubFee(long priceInCents, String organiserId) {
        return percentageFee(priceInCents, sportsHubFeeBps(organiserId));
    }

    public static PriceQuote quote(
            EventData eventData,
            ResolvedEventTicketType ticketType,
            int quantity,
            @Nullable Timestamp pricingTime,
            @Nullable Transaction transaction) {
        Instant effectiveTime = pricingTime != null
                ? Instant.ofEpochSecond(pricingTime.getSeconds(), pricingTime.getNanos())
                : Instant.now();
        return quote(eventData, ticketType, quantity, effectiveTime, transaction);
    }

    public static PriceQuote quote(
            EventData eventData,
            ResolvedEventTicketType ticketType,
            int quantity,
            Instant now,
            @Nullable Transaction transaction) {
        if (quantity < 1) {
            throw new IllegalArgumentException("Quantity must be at least 1");
        }
        int unitPrice = ticketType.getPrice() != null ? ticketType.getPrice() : 0;
        int subtotal = Math.multiplyExact(unitPrice, quantity);
        if (subtotal <= 0) {
            return new PriceQuote(unitPrice, quantity, subtotal, 0, subtotal, List.of());
        }

        List<Promo> promos = PromoService.getActivePromosForTicketType(eventData, ticketType.getId(), transaction);
        if (promos.isEmpty()) {
            return new PriceQuote(unitPrice, quantity, subtotal, 0, subtotal, List.of());
        }

        long runningTotal = subtotal;
        List<String> appliedNames = new ArrayList<>();
        for (Promo promo : promos) {
            long discount = promo.calculateDiscount(runningTotal, quantity, now);
            if (discount > 0) {
                runningTotal -= Math.min(discount, runningTotal);
                if (promo.getName() != null && !promo.getName().isBlank()) {
                    appliedNames.add(promo.getName());
                }
            }
        }

        if (runningTotal <= 0) {
            return new PriceQuote(unitPrice, quantity, subtotal, subtotal, 0, appliedNames);
        }

        // Keep paid checkouts at or above Stripe's minimum charge amount, and align to whole cents
        // per ticket so single-line-item checkouts and order totals match exactly.
        int minPaidTotal = Math.min(subtotal, StripeService.MIN_PRICE_AMOUNT_FOR_STRIPE_CHECKOUT);
        int minUnitPrice = (int) Math.ceil((double) minPaidTotal / quantity);
        int discountedUnitPrice = Math.min(unitPrice, Math.max(Math.toIntExact(runningTotal / quantity), minUnitPrice));
        int finalTotal = Math.multiplyExact(discountedUnitPrice, quantity);
        int totalDiscount = subtotal - finalTotal;
        return new PriceQuote(unitPrice, quantity, subtotal, totalDiscount, finalTotal, appliedNames);
    }
}
