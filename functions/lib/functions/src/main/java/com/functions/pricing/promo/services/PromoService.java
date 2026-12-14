package com.functions.pricing.promo.services;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import javax.annotation.Nullable;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.functions.events.models.EventData;
import com.functions.events.models.EventPromo;
import com.functions.events.models.EventTicketType;
import com.functions.global.exceptions.NotFoundException;
import com.functions.global.services.EventAuthorizationService;
import com.functions.pricing.promo.models.EarlyBirdPromo;
import com.functions.pricing.promo.models.GroupDealPromo;
import com.functions.pricing.promo.models.Promo;
import com.functions.pricing.promo.models.PromoAmountType;
import com.functions.pricing.promo.models.PromoRecord;
import com.functions.pricing.promo.models.PromoType;
import com.functions.pricing.promo.models.requests.CreatePromoRequest;
import com.functions.pricing.promo.models.requests.UpdatePromoRequest;
import com.functions.pricing.promo.repositories.PromoRepository;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.Transaction;

public class PromoService {
    private static final Logger logger = LoggerFactory.getLogger(PromoService.class);

    public static PromoRecord createPromo(String organiserId, CreatePromoRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Request body is required");
        }
        Promo promo = buildValidatedPromo(
                organiserId,
                request.name(),
                request.type(),
                request.amountType(),
                request.amount(),
                request.groupSize(),
                request.endsAt());
        boolean isActive = request.isActive() == null || request.isActive();
        PromoRecord created = PromoRepository.create(promo, isActive);
        logger.info("Created promo {} for organiser {} (type={}, isActive={})",
                created.promo().getPromoId(), organiserId, promo.getType(), isActive);
        return created;
    }

    public static PromoRecord updatePromo(String organiserId, UpdatePromoRequest request) {
        if (request == null || request.promoId() == null || request.promoId().isBlank()) {
            throw new IllegalArgumentException("promoId is required");
        }
        PromoRecord existing = PromoRepository.findById(request.promoId())
                .orElseThrow(() -> new NotFoundException("Promo not found: " + request.promoId()));
        EventAuthorizationService.requireMatchingUser(
                organiserId,
                existing.promo().getOrganiserId(),
                "You are not allowed to update this promo");

        Promo updated = buildValidatedPromo(
                organiserId,
                request.name(),
                request.type(),
                request.amountType(),
                request.amount(),
                request.groupSize(),
                request.endsAt());
        boolean targetActive = request.isActive() != null ? request.isActive() : existing.isActive();
        PromoRecord saved = PromoRepository.update(existing, updated, targetActive);
        logger.info("Updated promo {} for organiser {} (type={}, isActive={})",
                saved.promo().getPromoId(), organiserId, updated.getType(), targetActive);
        return saved;
    }

    public static String deletePromo(String organiserId, String promoId) {
        if (promoId == null || promoId.isBlank()) {
            throw new IllegalArgumentException("promoId is required");
        }
        PromoRecord existing = PromoRepository.findById(promoId)
                .orElseThrow(() -> new NotFoundException("Promo not found: " + promoId));
        EventAuthorizationService.requireMatchingUser(
                organiserId,
                existing.promo().getOrganiserId(),
                "You are not allowed to delete this promo");

        PromoRepository.delete(existing);
        logger.info("Deleted promo {} for organiser {}", promoId, organiserId);
        return promoId;
    }

    public static List<PromoRecord> getPromosForOrganiser(String organiserId) {
        return PromoRepository.listByOrganiser(organiserId);
    }

    /**
     * Resolves active promos attached to a ticket type in list order.
     * Skips missing, inactive, or other-organiser promos so checkout still succeeds.
     */
    public static List<Promo> getActivePromosForTicketType(
            EventData eventData, String ticketTypeId, @Nullable Transaction transaction) {
        if (eventData == null || ticketTypeId == null || ticketTypeId.isBlank()) {
            return List.of();
        }
        String eventOrganiserId = eventData.getOrganiserId();
        if (eventOrganiserId == null || eventOrganiserId.isBlank()) {
            return List.of();
        }
        Map<String, List<EventPromo>> eventPromos = eventData.getEventPromos();
        if (eventPromos == null || eventPromos.isEmpty()) {
            return List.of();
        }
        List<EventPromo> attached = eventPromos.get(ticketTypeId);
        if (attached == null || attached.isEmpty()) {
            return List.of();
        }

        Set<String> uniqueIds = new LinkedHashSet<>();
        for (EventPromo entry : attached) {
            if (entry != null && entry.getPromoId() != null && !entry.getPromoId().isBlank()) {
                uniqueIds.add(entry.getPromoId());
            }
        }

        List<Promo> activePromos = new ArrayList<>();
        for (String promoId : uniqueIds) {
            Optional<Promo> maybePromo = PromoRepository.findActiveById(promoId, transaction);
            if (maybePromo.isEmpty()) {
                logger.info("Skipping missing or inactive promo {} for event {} ticketType {}",
                        promoId, eventData.getEventId(), ticketTypeId);
                continue;
            }
            Promo promo = maybePromo.get();
            if (!eventOrganiserId.equals(promo.getOrganiserId())) {
                logger.warn("Skipping promo {} owned by {} for event {} owned by {}",
                        promoId, promo.getOrganiserId(), eventData.getEventId(), eventOrganiserId);
                continue;
            }
            activePromos.add(promo);
        }
        return activePromos;
    }

    /**
     * Resolves active, currently available promos for every paid ticket type on an event.
     * Deduplicates repository lookups when multiple ticket types share a promo.
     */
    public static Map<String, List<Promo>> getActivePromosForEvent(EventData eventData, Instant now) {
        if (eventData == null) {
            return Map.of();
        }
        String eventOrganiserId = eventData.getOrganiserId();
        if (eventOrganiserId == null || eventOrganiserId.isBlank()) {
            return Map.of();
        }
        Map<String, List<EventPromo>> eventPromos = eventData.getEventPromos();
        if (eventPromos == null || eventPromos.isEmpty()) {
            return Map.of();
        }
        Map<String, EventTicketType> ticketTypes = eventData.getEventTicketTypes();
        boolean filterByTicketTypes = ticketTypes != null && !ticketTypes.isEmpty();

        Map<String, Optional<Promo>> promoCache = new HashMap<>();
        Map<String, List<Promo>> result = new LinkedHashMap<>();

        for (Map.Entry<String, List<EventPromo>> entry : eventPromos.entrySet()) {
            String ticketTypeId = entry.getKey();
            List<EventPromo> attached = entry.getValue();
            if (ticketTypeId == null || ticketTypeId.isBlank() || attached == null || attached.isEmpty()) {
                continue;
            }
            if (filterByTicketTypes) {
                EventTicketType ticketType = ticketTypes.get(ticketTypeId);
                if (ticketType == null || ticketType.getPrice() == null || ticketType.getPrice() <= 0) {
                    continue;
                }
            }

            Set<String> uniqueIds = new LinkedHashSet<>();
            for (EventPromo promoRef : attached) {
                if (promoRef != null && promoRef.getPromoId() != null && !promoRef.getPromoId().isBlank()) {
                    uniqueIds.add(promoRef.getPromoId());
                }
            }

            List<Promo> resolved = new ArrayList<>();
            for (String promoId : uniqueIds) {
                Optional<Promo> maybePromo = promoCache.computeIfAbsent(
                        promoId, id -> PromoRepository.findActiveById(id, null));
                if (maybePromo.isEmpty()) {
                    continue;
                }
                Promo promo = maybePromo.get();
                if (!eventOrganiserId.equals(promo.getOrganiserId())) {
                    logger.warn("Skipping promo {} owned by {} for event {} owned by {}",
                            promoId, promo.getOrganiserId(), eventData.getEventId(), eventOrganiserId);
                    continue;
                }
                if (!promo.isAvailableAt(now)) {
                    continue;
                }
                resolved.add(promo);
            }

            if (!resolved.isEmpty()) {
                result.put(ticketTypeId, resolved);
            }
        }
        return result;
    }

    private static Promo buildValidatedPromo(
            String organiserId,
            String name,
            PromoType type,
            PromoAmountType amountType,
            Integer amount,
            Integer groupSize,
            Timestamp endsAt) {
        if (type == null) {
            throw new IllegalArgumentException("Promo type is required");
        }
        String trimmedName = name == null ? null : name.trim();
        Promo promo = switch (type) {
            case GROUP_DEAL -> new GroupDealPromo(organiserId, trimmedName, amountType, amount, groupSize);
            case EARLY_BIRD -> new EarlyBirdPromo(organiserId, trimmedName, amountType, amount, endsAt);
        };
        promo.validate();
        return promo;
    }
}
