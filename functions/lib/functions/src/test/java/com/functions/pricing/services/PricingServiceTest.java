package com.functions.pricing.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mockStatic;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.Test;
import org.mockito.MockedStatic;

import com.functions.events.models.EventData;
import com.functions.events.models.EventPromo;
import com.functions.events.models.EventTicketType;
import com.functions.events.models.ResolvedEventTicketType;
import com.functions.events.services.EventTicketTypeService;
import com.functions.pricing.models.PriceQuote;
import com.functions.pricing.promo.models.EarlyBirdPromo;
import com.functions.pricing.promo.models.GroupDealPromo;
import com.functions.pricing.promo.models.PromoAmountType;
import com.functions.pricing.promo.repositories.PromoRepository;
import com.google.cloud.Timestamp;

public class PricingServiceTest {
    private static final String EXEMPT_ORGANISER_ID = "KOy7g8V970QGRW0dlJdrf6zSmiV2";
    private static final String STANDARD_ORGANISER_ID = "organiser-1";
    private static final Instant NOW = Instant.parse("2026-10-01T10:00:00Z");

    @Test
    public void stripeFeeIsOnePointSixFivePercentPlusThirtyCentsForExemptOrganisers() {
        // $100.00 -> 30c + 1.65% = 195c
        assertEquals(195L, PricingService.calculateStripeFee(10_000L, EXEMPT_ORGANISER_ID));
        // 1001c does not divide evenly, so the fee rounds up.
        assertEquals(47L, PricingService.calculateStripeFee(1_001L, EXEMPT_ORGANISER_ID));
    }

    @Test
    public void stripeFeeAddsTheOnePercentSportsHubFeeForStandardOrganisers() {
        // $100.00 -> 30c + 1.65% Stripe + 1% SportsHub = 295c
        assertEquals(295L, PricingService.calculateStripeFee(10_000L, STANDARD_ORGANISER_ID));
        assertEquals(57L, PricingService.calculateStripeFee(1_001L, STANDARD_ORGANISER_ID));
        assertEquals(100L, PricingService.calculateSportsHubFee(10_000L, STANDARD_ORGANISER_ID));
        assertEquals(0L, PricingService.calculateSportsHubFee(10_000L, EXEMPT_ORGANISER_ID));
    }

    @Test
    public void anuBadmintonPaysHalfAPercentAndRoundsTheCombinedSurchargeOnce() {
        String organiserId = "IMeDGvNIZ1c74R0Hq2rrlemPaGl1";
        assertEquals(50L, PricingService.calculateSportsHubFee(10_000L, organiserId));
        assertEquals(245L, PricingService.calculateStripeFee(10_000L, organiserId));
        assertEquals(6L, PricingService.calculateSportsHubFee(1_001L, organiserId));
        assertEquals(52L, PricingService.calculateStripeFee(1_001L, organiserId));
    }

    @Test
    public void quoteWithoutEventPromosReturnsSubtotalWithoutReadingRepository() {
        EventData event = eventWithTicket(1500, null);
        ResolvedEventTicketType ticket = EventTicketTypeService.resolveById(event, "ticket-1");

        try (MockedStatic<PromoRepository> repo = mockStatic(PromoRepository.class)) {
            PriceQuote quote = PricingService.quote(event, ticket, 2, NOW, null);

            assertEquals(new PriceQuote(1500, 2, 3000, 0, 3000, List.of()), quote);
            repo.verifyNoInteractions();
        }
    }

    @Test
    public void quoteForFreeTicketReturnsZeroWithoutReadingRepository() {
        EventData event = eventWithTicket(0, List.of(new EventPromo("promo-1")));
        ResolvedEventTicketType ticket = EventTicketTypeService.resolveById(event, "ticket-1");

        try (MockedStatic<PromoRepository> repo = mockStatic(PromoRepository.class)) {
            PriceQuote quote = PricingService.quote(event, ticket, 2, NOW, null);

            assertEquals(new PriceQuote(0, 2, 0, 0, 0, List.of()), quote);
            repo.verifyNoInteractions();
        }
    }

    @Test(expected = IllegalArgumentException.class)
    public void quoteRejectsQuantityBelowOne() {
        EventData event = eventWithTicket(1000, null);
        ResolvedEventTicketType ticket = EventTicketTypeService.resolveById(event, "ticket-1");

        PricingService.quote(event, ticket, 0, NOW, null);
    }

    @Test
    public void quoteAppliesFlatAndPercentGroupDealsWithWholeCentAlignment() {
        EventData event = eventWithTicket(1000, List.of(new EventPromo("promo-group")));
        ResolvedEventTicketType ticket = EventTicketTypeService.resolveById(event, "ticket-1");
        GroupDealPromo flatDeal = new GroupDealPromo(
                STANDARD_ORGANISER_ID, "Buy 2 Save $5", PromoAmountType.FLAT, 500, 2);

        try (MockedStatic<PromoRepository> repo = mockStatic(PromoRepository.class)) {
            repo.when(() -> PromoRepository.findActiveById(eq("promo-group"), any()))
                    .thenReturn(Optional.of(flatDeal));

            // Below group size: no discount.
            assertEquals(new PriceQuote(1000, 1, 1000, 0, 1000, List.of()),
                    PricingService.quote(event, ticket, 1, NOW, null));
            // Exact group: $20 - $5 = $15.
            assertEquals(new PriceQuote(1000, 2, 2000, 500, 1500, List.of("Buy 2 Save $5")),
                    PricingService.quote(event, ticket, 2, NOW, null));
            // Non-multiple: 2500 / 3 aligns down to 833c per ticket (2499c total, 501c discount).
            assertEquals(new PriceQuote(1000, 3, 3000, 501, 2499, List.of("Buy 2 Save $5")),
                    PricingService.quote(event, ticket, 3, NOW, null));
            // Multiple groups: 4 tickets = 2 groups -> $10 off.
            assertEquals(new PriceQuote(1000, 4, 4000, 1000, 3000, List.of("Buy 2 Save $5")),
                    PricingService.quote(event, ticket, 4, NOW, null));

            GroupDealPromo percentDeal = new GroupDealPromo(
                    STANDARD_ORGANISER_ID, "Pair 10% Off", PromoAmountType.PERCENT, 10, 2);
            repo.when(() -> PromoRepository.findActiveById(eq("promo-group"), any()))
                    .thenReturn(Optional.of(percentDeal));

            // 3 tickets -> 2 grouped tickets get 10% off (200c off 3000c = 2800c -> 933c * 3 = 2799c).
            assertEquals(new PriceQuote(1000, 3, 3000, 201, 2799, List.of("Pair 10% Off")),
                    PricingService.quote(event, ticket, 3, NOW, null));
        }
    }

    @Test
    public void quoteAppliesEarlyBirdBeforeDeadlineAndSkipsAtOrAfterDeadline() {
        EventData event = eventWithTicket(2000, List.of(new EventPromo("promo-eb")));
        ResolvedEventTicketType ticket = EventTicketTypeService.resolveById(event, "ticket-1");
        Timestamp endsAt = Timestamp.ofTimeSecondsAndNanos(NOW.plusSeconds(60).getEpochSecond(), 0);
        EarlyBirdPromo earlyBird = new EarlyBirdPromo(
                STANDARD_ORGANISER_ID, "Early Bird", PromoAmountType.FLAT, 300, endsAt);

        try (MockedStatic<PromoRepository> repo = mockStatic(PromoRepository.class)) {
            repo.when(() -> PromoRepository.findActiveById(eq("promo-eb"), any()))
                    .thenReturn(Optional.of(earlyBird));

            // Before deadline: 300c off per ticket.
            PriceQuote before = PricingService.quote(
                    event, ticket, 2, Timestamp.ofTimeSecondsAndNanos(NOW.getEpochSecond(), 0), null);
            assertEquals(new PriceQuote(2000, 2, 4000, 600, 3400, List.of("Early Bird")), before);

            // At exact deadline: expired.
            PriceQuote atDeadline = PricingService.quote(event, ticket, 2, endsAt, null);
            assertEquals(new PriceQuote(2000, 2, 4000, 0, 4000, List.of()), atDeadline);
        }
    }

    @Test
    public void quoteStacksPromosInAttachedOrder() {
        EventData event = eventWithTicket(1000, List.of(new EventPromo("p1"), new EventPromo("p2")));
        ResolvedEventTicketType ticket = EventTicketTypeService.resolveById(event, "ticket-1");
        Timestamp endsAt = Timestamp.ofTimeSecondsAndNanos(NOW.plusSeconds(3600).getEpochSecond(), 0);
        EarlyBirdPromo earlyBird = new EarlyBirdPromo(
                STANDARD_ORGANISER_ID, "Early Bird 10%", PromoAmountType.PERCENT, 10, endsAt);
        GroupDealPromo groupDeal = new GroupDealPromo(
                STANDARD_ORGANISER_ID, "Pair $2 Off", PromoAmountType.FLAT, 200, 2);

        try (MockedStatic<PromoRepository> repo = mockStatic(PromoRepository.class)) {
            repo.when(() -> PromoRepository.findActiveById(eq("p1"), any())).thenReturn(Optional.of(earlyBird));
            repo.when(() -> PromoRepository.findActiveById(eq("p2"), any())).thenReturn(Optional.of(groupDeal));

            // 2000 -> -10% (200) = 1800 -> -200 = 1600.
            PriceQuote quote = PricingService.quote(event, ticket, 2, NOW, null);
            assertEquals(new PriceQuote(1000, 2, 2000, 400, 1600, List.of("Early Bird 10%", "Pair $2 Off")), quote);
        }
    }

    @Test
    public void quoteClampsPositiveDiscountedTotalToStripeMinimumAndAllowsZeroOnFullDiscount() {
        EventData event = eventWithTicket(100, List.of(new EventPromo("promo-1")));
        ResolvedEventTicketType ticket = EventTicketTypeService.resolveById(event, "ticket-1");
        Timestamp endsAt = Timestamp.ofTimeSecondsAndNanos(NOW.plusSeconds(3600).getEpochSecond(), 0);

        try (MockedStatic<PromoRepository> repo = mockStatic(PromoRepository.class)) {
            // 90% off 100c leaves 10c (> 0), which clamps up to Stripe's 50c minimum.
            EarlyBirdPromo ninetyOff = new EarlyBirdPromo(
                    STANDARD_ORGANISER_ID, "90% Off", PromoAmountType.PERCENT, 90, endsAt);
            repo.when(() -> PromoRepository.findActiveById(eq("promo-1"), any())).thenReturn(Optional.of(ninetyOff));
            assertEquals(new PriceQuote(100, 1, 100, 50, 50, List.of("90% Off")),
                    PricingService.quote(event, ticket, 1, NOW, null));

            // 100% off leaves 0c, which stays free without clamping.
            EarlyBirdPromo free = new EarlyBirdPromo(
                    STANDARD_ORGANISER_ID, "Free", PromoAmountType.PERCENT, 100, endsAt);
            repo.when(() -> PromoRepository.findActiveById(eq("promo-1"), any())).thenReturn(Optional.of(free));
            assertEquals(new PriceQuote(100, 1, 100, 100, 0, List.of("Free")),
                    PricingService.quote(event, ticket, 1, NOW, null));
        }
    }

    @Test
    public void quoteSkipsMissingOrInactivePromos() {
        EventData event = eventWithTicket(1000, List.of(new EventPromo("missing"), new EventPromo("active")));
        ResolvedEventTicketType ticket = EventTicketTypeService.resolveById(event, "ticket-1");
        GroupDealPromo active = new GroupDealPromo(
                STANDARD_ORGANISER_ID, "Pair Deal", PromoAmountType.FLAT, 400, 2);

        try (MockedStatic<PromoRepository> repo = mockStatic(PromoRepository.class)) {
            repo.when(() -> PromoRepository.findActiveById(eq("missing"), any())).thenReturn(Optional.empty());
            repo.when(() -> PromoRepository.findActiveById(eq("active"), any())).thenReturn(Optional.of(active));

            PriceQuote quote = PricingService.quote(event, ticket, 2, NOW, null);
            assertEquals(new PriceQuote(1000, 2, 2000, 400, 1600, List.of("Pair Deal")), quote);
            assertTrue(quote.appliedPromoNames().size() == 1);
        }
    }

    private static EventData eventWithTicket(int priceCents, List<EventPromo> promos) {
        EventTicketType ticket = new EventTicketType();
        ticket.setId("ticket-1");
        ticket.setName("General Admission");
        ticket.setPrice(priceCents);
        ticket.setCapacity(10);
        ticket.setVacancy(10);
        EventData event = new EventData();
        event.setEventId("event-1");
        event.setOrganiserId(STANDARD_ORGANISER_ID);
        event.setEventTicketTypes(Map.of("ticket-1", ticket));
        if (promos != null) {
            event.setEventPromos(Map.of("ticket-1", promos));
        }
        return event;
    }
}
