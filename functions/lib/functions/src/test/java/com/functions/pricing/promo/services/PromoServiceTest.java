package com.functions.pricing.promo.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.Test;
import org.mockito.MockedStatic;

import com.functions.events.models.EventData;
import com.functions.events.models.EventPromo;
import com.functions.events.models.EventTicketType;
import com.functions.events.repositories.EventsRepository;
import com.functions.global.exceptions.AuthorizationException;
import com.functions.global.exceptions.NotFoundException;
import com.functions.global.models.AuthContext;
import com.functions.pricing.promo.handlers.GetPromosForEventHandler;
import com.functions.pricing.promo.models.EarlyBirdPromo;
import com.functions.pricing.promo.models.GroupDealPromo;
import com.functions.pricing.promo.models.Promo;
import com.functions.pricing.promo.models.PromoAmountType;
import com.functions.pricing.promo.models.PromoRecord;
import com.functions.pricing.promo.models.PromoType;
import com.functions.pricing.promo.models.requests.CreatePromoRequest;
import com.functions.pricing.promo.models.requests.GetPromosForEventRequest;
import com.functions.pricing.promo.models.requests.UpdatePromoRequest;
import com.functions.pricing.promo.models.responses.GetPromosForEventResponse;
import com.functions.pricing.promo.repositories.PromoRepository;
import com.functions.utils.JavaUtils;
import com.google.cloud.Timestamp;

public class PromoServiceTest {
    private static final String ORGANISER = "organiser-1";
    private static final Timestamp ENDS_AT = Timestamp.parseTimestamp("2026-12-01T00:00:00Z");

    @Test
    public void createPromoTrimsNameAndDefaultsActiveTrue() {
        CreatePromoRequest request = new CreatePromoRequest(
                "  Buy 2 Save $5  ", PromoType.GROUP_DEAL, PromoAmountType.FLAT, 500, 2, null, null);

        try (MockedStatic<PromoRepository> repo = mockStatic(PromoRepository.class)) {
            repo.when(() -> PromoRepository.create(any(Promo.class), eq(true)))
                    .thenAnswer(inv -> {
                        Promo promo = inv.getArgument(0);
                        promo.setPromoId("promo-1");
                        return new PromoRecord(promo, true);
                    });

            PromoRecord created = PromoService.createPromo(ORGANISER, request);

            assertTrue(created.isActive());
            assertEquals("promo-1", created.promo().getPromoId());
            assertEquals(ORGANISER, created.promo().getOrganiserId());
            assertEquals("Buy 2 Save $5", created.promo().getName());
            assertEquals(PromoType.GROUP_DEAL, created.promo().getType());
        }
    }

    @Test
    public void createPromoRejectsInvalidInputs() {
        List<CreatePromoRequest> invalidRequests = List.of(
                new CreatePromoRequest("Deal", null, PromoAmountType.FLAT, 500, 2, null, true),
                new CreatePromoRequest("   ", PromoType.GROUP_DEAL, PromoAmountType.FLAT, 500, 2, null, true),
                new CreatePromoRequest("Deal", PromoType.GROUP_DEAL, null, 500, 2, null, true),
                new CreatePromoRequest("Deal", PromoType.GROUP_DEAL, PromoAmountType.FLAT, 0, 2, null, true),
                new CreatePromoRequest("Deal", PromoType.GROUP_DEAL, PromoAmountType.PERCENT, 101, 2, null, true),
                new CreatePromoRequest("Deal", PromoType.GROUP_DEAL, PromoAmountType.FLAT, 500, 1, null, true),
                new CreatePromoRequest("Early", PromoType.EARLY_BIRD, PromoAmountType.FLAT, 500, null, null, true));

        try (MockedStatic<PromoRepository> repo = mockStatic(PromoRepository.class)) {
            expectIllegalArgument(() -> PromoService.createPromo(ORGANISER, null));
            for (CreatePromoRequest invalid : invalidRequests) {
                expectIllegalArgument(() -> PromoService.createPromo(ORGANISER, invalid));
            }
            repo.verifyNoInteractions();
        }
    }

    @Test
    public void updatePromoEnforcesOwnershipAndPreservesExistingActiveStateWhenOmitted() {
        GroupDealPromo existingPromo = new GroupDealPromo(ORGANISER, "Old", PromoAmountType.FLAT, 200, 2);
        existingPromo.setPromoId("promo-1");
        PromoRecord existing = new PromoRecord(existingPromo, false);
        UpdatePromoRequest request = new UpdatePromoRequest(
                "promo-1", "New", PromoType.EARLY_BIRD, PromoAmountType.PERCENT, 15, null, ENDS_AT, null);

        try (MockedStatic<PromoRepository> repo = mockStatic(PromoRepository.class)) {
            repo.when(() -> PromoRepository.findById("promo-1")).thenReturn(Optional.of(existing));
            repo.when(() -> PromoRepository.update(eq(existing), any(Promo.class), eq(false)))
                    .thenAnswer(inv -> {
                        Promo updated = inv.getArgument(1);
                        updated.setPromoId("promo-1");
                        return new PromoRecord(updated, false);
                    });

            try {
                PromoService.updatePromo("other-organiser", request);
                fail("Expected AuthorizationException");
            } catch (AuthorizationException expected) {
            }

            PromoRecord saved = PromoService.updatePromo(ORGANISER, request);
            assertFalse(saved.isActive());
            assertTrue(saved.promo() instanceof EarlyBirdPromo);
            assertEquals("New", saved.promo().getName());
        }
    }

    @Test(expected = NotFoundException.class)
    public void updatePromoThrowsNotFoundWhenMissing() {
        UpdatePromoRequest request = new UpdatePromoRequest(
                "missing", "New", PromoType.GROUP_DEAL, PromoAmountType.FLAT, 200, 2, null, true);

        try (MockedStatic<PromoRepository> repo = mockStatic(PromoRepository.class)) {
            repo.when(() -> PromoRepository.findById("missing")).thenReturn(Optional.empty());
            PromoService.updatePromo(ORGANISER, request);
        }
    }

    @Test
    public void deletePromoEnforcesOwnershipAndDeletesForOwner() {
        GroupDealPromo existingPromo = new GroupDealPromo(ORGANISER, "Deal", PromoAmountType.FLAT, 200, 2);
        existingPromo.setPromoId("promo-1");
        PromoRecord existing = new PromoRecord(existingPromo, true);

        try (MockedStatic<PromoRepository> repo = mockStatic(PromoRepository.class)) {
            repo.when(() -> PromoRepository.findById("promo-1")).thenReturn(Optional.of(existing));

            try {
                PromoService.deletePromo("other-organiser", "promo-1");
                fail("Expected AuthorizationException");
            } catch (AuthorizationException expected) {
            }
            repo.verify(() -> PromoRepository.delete(any()), org.mockito.Mockito.never());

            assertEquals("promo-1", PromoService.deletePromo(ORGANISER, "promo-1"));
            repo.verify(() -> PromoRepository.delete(existing));
        }
    }

    @Test
    public void getActivePromosForTicketTypeDeduplicatesPreservesOrderAndSkipsMissingOrOtherOrganiser() {
        EventData event = new EventData();
        event.setEventId("event-1");
        event.setOrganiserId(ORGANISER);
        event.setEventPromos(Map.of("ticket-1", List.of(
                new EventPromo("p1"),
                new EventPromo("missing"),
                new EventPromo("other-owner"),
                new EventPromo("p1"),
                new EventPromo("p2"))));
        GroupDealPromo p1 = new GroupDealPromo(ORGANISER, "First", PromoAmountType.FLAT, 200, 2);
        GroupDealPromo other = new GroupDealPromo("other-organiser", "Foreign", PromoAmountType.FLAT, 500, 2);
        EarlyBirdPromo p2 = new EarlyBirdPromo(ORGANISER, "Second", PromoAmountType.PERCENT, 10, ENDS_AT);

        try (MockedStatic<PromoRepository> repo = mockStatic(PromoRepository.class)) {
            repo.when(() -> PromoRepository.findActiveById("p1", null)).thenReturn(Optional.of(p1));
            repo.when(() -> PromoRepository.findActiveById("missing", null)).thenReturn(Optional.empty());
            repo.when(() -> PromoRepository.findActiveById("other-owner", null)).thenReturn(Optional.of(other));
            repo.when(() -> PromoRepository.findActiveById("p2", null)).thenReturn(Optional.of(p2));

            List<Promo> promos = PromoService.getActivePromosForTicketType(event, "ticket-1", null);

            assertEquals(List.of(p1, p2), promos);
            repo.verify(() -> PromoRepository.findActiveById("p1", null));
        }

        event.setOrganiserId(null);
        try (MockedStatic<PromoRepository> repo = mockStatic(PromoRepository.class)) {
            assertEquals(List.of(), PromoService.getActivePromosForTicketType(event, "ticket-1", null));
            repo.verifyNoInteractions();
        }
    }

    @Test
    public void promoRecordRoundTripsBothPromoSubtypesThroughObjectMapper() throws Exception {
        EarlyBirdPromo earlyBird = new EarlyBirdPromo(ORGANISER, "Early Bird", PromoAmountType.PERCENT, 20, ENDS_AT);
        earlyBird.setPromoId("eb-1");
        GroupDealPromo groupDeal = new GroupDealPromo(ORGANISER, "Group Deal", PromoAmountType.FLAT, 500, 2);
        groupDeal.setPromoId("gd-1");

        String ebJson = JavaUtils.objectMapper.writeValueAsString(new PromoRecord(earlyBird, true));
        PromoRecord ebParsed = JavaUtils.objectMapper.readValue(ebJson, PromoRecord.class);
        assertTrue(ebParsed.isActive());
        assertTrue(ebParsed.promo() instanceof EarlyBirdPromo);
        assertEquals(ENDS_AT, ((EarlyBirdPromo) ebParsed.promo()).getEndsAt());

        String gdJson = JavaUtils.objectMapper.writeValueAsString(new PromoRecord(groupDeal, false));
        PromoRecord gdParsed = JavaUtils.objectMapper.readValue(gdJson, PromoRecord.class);
        assertFalse(gdParsed.isActive());
        assertTrue(gdParsed.promo() instanceof GroupDealPromo);
        assertEquals(Integer.valueOf(2), ((GroupDealPromo) gdParsed.promo()).getGroupSize());
    }

    @Test
    public void getActivePromosForEventFiltersExpiredFreeDeletedAndDeduplicatesReads() throws Exception {
        Instant now = Instant.parse("2026-12-01T00:00:00Z");
        EventTicketType paid = new EventTicketType();
        paid.setId("ticket-paid");
        paid.setName("General");
        paid.setPrice(2000);

        EventTicketType vip = new EventTicketType();
        vip.setId("ticket-vip");
        vip.setName("VIP");
        vip.setPrice(4000);

        EventTicketType free = new EventTicketType();
        free.setId("ticket-free");
        free.setName("Free");
        free.setPrice(0);

        EventData event = new EventData();
        event.setEventId("event-1");
        event.setOrganiserId(ORGANISER);
        event.setEventTicketTypes(Map.of(
                "ticket-paid", paid,
                "ticket-vip", vip,
                "ticket-free", free));

        Map<String, List<EventPromo>> attached = new LinkedHashMap<>();
        attached.put("ticket-paid", List.of(
                new EventPromo("shared-group"),
                new EventPromo("active-eb"),
                new EventPromo("expired-eb"),
                new EventPromo("other-org"),
                new EventPromo("missing")));
        attached.put("ticket-vip", List.of(new EventPromo("shared-group")));
        attached.put("ticket-free", List.of(new EventPromo("shared-group")));
        attached.put("ticket-deleted", List.of(new EventPromo("shared-group")));
        event.setEventPromos(attached);

        GroupDealPromo sharedGroup = new GroupDealPromo(ORGANISER, "Bring a friend", PromoAmountType.FLAT, 500, 2);
        sharedGroup.setPromoId("shared-group");
        EarlyBirdPromo activeEb = new EarlyBirdPromo(
                ORGANISER, "Early Bird", PromoAmountType.PERCENT, 15, Timestamp.parseTimestamp("2026-12-10T00:00:00Z"));
        activeEb.setPromoId("active-eb");
        EarlyBirdPromo expiredEb = new EarlyBirdPromo(
                ORGANISER, "Expired", PromoAmountType.FLAT, 300, Timestamp.parseTimestamp("2026-11-30T23:59:59Z"));
        expiredEb.setPromoId("expired-eb");
        GroupDealPromo otherOrg = new GroupDealPromo("other", "Foreign", PromoAmountType.FLAT, 500, 2);
        otherOrg.setPromoId("other-org");

        try (MockedStatic<PromoRepository> repo = mockStatic(PromoRepository.class)) {
            repo.when(() -> PromoRepository.findActiveById("shared-group", null)).thenReturn(Optional.of(sharedGroup));
            repo.when(() -> PromoRepository.findActiveById("active-eb", null)).thenReturn(Optional.of(activeEb));
            repo.when(() -> PromoRepository.findActiveById("expired-eb", null)).thenReturn(Optional.of(expiredEb));
            repo.when(() -> PromoRepository.findActiveById("other-org", null)).thenReturn(Optional.of(otherOrg));
            repo.when(() -> PromoRepository.findActiveById("missing", null)).thenReturn(Optional.empty());

            Map<String, List<Promo>> result = PromoService.getActivePromosForEvent(event, now);

            assertEquals(Map.of(
                    "ticket-paid", List.of(sharedGroup, activeEb),
                    "ticket-vip", List.of(sharedGroup)), result);
            repo.verify(() -> PromoRepository.findActiveById("shared-group", null), times(1));

            String json = JavaUtils.objectMapper.writeValueAsString(new GetPromosForEventResponse(result));
            GetPromosForEventResponse parsed = JavaUtils.objectMapper.readValue(json, GetPromosForEventResponse.class);
            assertEquals(2, parsed.promosByTicketType().get("ticket-paid").size());
            assertTrue(parsed.promosByTicketType().get("ticket-paid").get(0) instanceof GroupDealPromo);
            assertTrue(parsed.promosByTicketType().get("ticket-paid").get(1) instanceof EarlyBirdPromo);
        }
    }

    @Test
    public void getPromosForEventHandlerValidatesEventIdAndResolvesActiveEvent() {
        GetPromosForEventHandler handler = new GetPromosForEventHandler();
        expectIllegalArgument(() -> handler.handle(null, AuthContext.anonymous()));
        expectIllegalArgument(() -> handler.handle(new GetPromosForEventRequest("  "), AuthContext.anonymous()));

        EventData event = new EventData();
        event.setEventId("event-1");
        event.setOrganiserId(ORGANISER);
        event.setEventPromos(Map.of("ticket-1", List.of(new EventPromo("p1"))));
        GroupDealPromo promo = new GroupDealPromo(ORGANISER, "Deal", PromoAmountType.FLAT, 500, 2);
        promo.setPromoId("p1");

        try (MockedStatic<EventsRepository> eventsRepo = mockStatic(EventsRepository.class);
             MockedStatic<PromoRepository> promoRepo = mockStatic(PromoRepository.class)) {
            eventsRepo.when(() -> EventsRepository.getActiveEventById("missing")).thenReturn(Optional.empty());
            eventsRepo.when(() -> EventsRepository.getActiveEventById("event-1")).thenReturn(Optional.of(event));
            promoRepo.when(() -> PromoRepository.findActiveById("p1", null)).thenReturn(Optional.of(promo));

            try {
                handler.handle(new GetPromosForEventRequest("missing"), AuthContext.anonymous());
                fail("Expected NotFoundException");
            } catch (NotFoundException expected) {
            }

            GetPromosForEventResponse response = handler.handle(
                    new GetPromosForEventRequest("event-1"), AuthContext.anonymous());
            assertEquals(Map.of("ticket-1", List.of(promo)), response.promosByTicketType());
        }
    }

    private static void expectIllegalArgument(Runnable action) {
        try {
            action.run();
            fail("Expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
        }
    }
}
