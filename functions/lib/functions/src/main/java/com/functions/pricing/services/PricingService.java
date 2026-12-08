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
import com.functions.pricing.promo.models.PromoAmountType;
import com.functions.pricing.promo.models.PromoType;
import com.functions.pricing.promo.services.PromoService;
import com.functions.stripe.services.StripeService;
import com.google.cloud.firestore.Transaction;

public class PricingService {
    private static final Logger logger = LoggerFactory.getLogger(PricingService.class);

    private static final double SPORTSHUB_FEE_PERCENTAGE = 0.01; // 1%
    private static final int STRIPE_FIXED_FEE_CENTS = 30;
    private static final double STRIPE_PERCENTAGE_FEE = 0.0165; // 1.65%

    private static final Set<String> SPORTSHUB_FEE_EXEMPT_ACCOUNTS = Set.of(
            "KOy7g8V970QGRW0dlJdrf6zSmiV2", // Going Global Volleyball Club
            "lF3ubYlMvdSpg9XR9J75PESF4Y32", // Sydney Thunder Volleyball
            "98PJNSoCmNU5zslxa1wIdZ3mPdf2", // Sydney Grass Volleyball
            "Pvwt23x0JrdlzomKHnJYcy3tJ8z2", // Raptors Volleyball Club
            "qfsJZjCeWtWb0RZzl7kNK2Mh1Xx1"  // Japan Volleyball AU Club
    );

    private static boolean isSportsHubFeeExempt(String organiserId) {
        return organiserId != null && SPORTSHUB_FEE_EXEMPT_ACCOUNTS.contains(organiserId);
    }

    /**
     * Calculates the Stripe surcharge passed to the customer (30c + 1.65%, plus 1% SportsHub fee
     * unless the organiser is exempt).
     */
    public static long calculateStripeFee(long priceInCents, String organiserId) {
        if (!isSportsHubFeeExempt(organiserId)) {
            long fee = (long) Math.ceil(STRIPE_FIXED_FEE_CENTS
                    + (priceInCents * (STRIPE_PERCENTAGE_FEE + SPORTSHUB_FEE_PERCENTAGE)));
            logger.info("Organiser {} is subject to SportHub fee. Adding {} to the fee percentage. Dynamic fee is {}",
                    organiserId, SPORTSHUB_FEE_PERCENTAGE, fee);
            return fee;
        }
        return (long) Math.ceil(STRIPE_FIXED_FEE_CENTS + (priceInCents * STRIPE_PERCENTAGE_FEE));
    }

    public static long calculateSportsHubFee(long priceInCents, String organiserId) {
        if (isSportsHubFeeExempt(organiserId)) {
            return 0;
        }
        return (long) Math.ceil(priceInCents * SPORTSHUB_FEE_PERCENTAGE);
    }

    public static PriceQuote quote(
            EventData eventData,
            ResolvedEventTicketType ticketType,
            int quantity,
            com.google.cloud.Timestamp pricingTime,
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
            @Nullable Transaction transaction) {
        return quote(eventData, ticketType, quantity, Instant.now(), transaction);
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
            long discount = calculatePromoDiscount(promo, runningTotal, quantity, now);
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

    private static long calculatePromoDiscount(Promo promo, long runningTotal, int quantity, Instant now) {
        if (promo.getType() == null || promo.getAmountType() == null
                || promo.getAmount() == null || promo.getAmount() <= 0) {
            return 0L;
        }

        if (promo.getType() == PromoType.EARLY_BIRD) {
            com.google.cloud.Timestamp endsAt = promo.getEndsAt();
            if (endsAt == null || !now.isBefore(Instant.ofEpochSecond(endsAt.getSeconds(), endsAt.getNanos()))) {
                return 0L;
            }
            if (promo.getAmountType() == PromoAmountType.FLAT) {
                return Math.multiplyExact(promo.getAmount().longValue(), (long) quantity);
            }
            return Math.round(runningTotal * (promo.getAmount() / 100.0));
        }

        if (promo.getType() == PromoType.GROUP_DEAL) {
            Integer groupSize = promo.getGroupSize();
            if (groupSize == null || groupSize < 2 || quantity < groupSize) {
                return 0L;
            }
            int groups = quantity / groupSize;
            if (promo.getAmountType() == PromoAmountType.FLAT) {
                return Math.multiplyExact(promo.getAmount().longValue(), (long) groups);
            }
            int groupedTickets = groups * groupSize;
            double groupedPortion = runningTotal * ((double) groupedTickets / quantity);
            return Math.round(groupedPortion * (promo.getAmount() / 100.0));
        }

        return 0L;
    }
}
