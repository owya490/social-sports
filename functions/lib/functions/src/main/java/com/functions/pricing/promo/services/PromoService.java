package com.functions.pricing.promo.services;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import javax.annotation.Nullable;

import com.functions.events.models.EventData;
import com.functions.events.models.EventPromo;
import com.functions.global.exceptions.NotFoundException;
import com.functions.global.services.EventAuthorizationService;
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

    public static PromoRecord createPromo(String organiserId, CreatePromoRequest request) throws Exception {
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
        boolean isPrivate = Boolean.TRUE.equals(request.isPrivate());
        return PromoRepository.create(promo, isActive, isPrivate);
    }

    public static PromoRecord updatePromo(String organiserId, UpdatePromoRequest request) throws Exception {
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
        boolean targetPrivate = request.isPrivate() != null ? request.isPrivate() : existing.isPrivate();
        return PromoRepository.update(existing, updated, targetActive, targetPrivate);
    }

    public static String deletePromo(String organiserId, String promoId) throws Exception {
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
        return promoId;
    }

    public static List<PromoRecord> getPromosForOrganiser(String organiserId) {
        return PromoRepository.listByOrganiser(organiserId);
    }

    /**
     * Resolves active promos attached to a ticket type in list order.
     * Missing or inactive promos are skipped so checkout still succeeds.
     */
    public static List<Promo> getActivePromosForTicketType(
            EventData eventData, String ticketTypeId, @Nullable Transaction transaction) {
        if (eventData == null || ticketTypeId == null || ticketTypeId.isBlank()) {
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
            Optional<Promo> promo = PromoRepository.findActiveById(promoId, transaction);
            promo.ifPresent(activePromos::add);
        }
        return activePromos;
    }

    private static Promo buildValidatedPromo(
            String organiserId,
            String name,
            PromoType type,
            PromoAmountType amountType,
            Integer amount,
            Integer groupSize,
            Timestamp endsAt) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Promo name is required");
        }
        if (type == null) {
            throw new IllegalArgumentException("Promo type is required");
        }
        if (amountType == null) {
            throw new IllegalArgumentException("Promo amountType is required");
        }
        if (amount == null || amount <= 0) {
            throw new IllegalArgumentException("Promo amount must be greater than 0");
        }
        if (amountType == PromoAmountType.PERCENT && amount > 100) {
            throw new IllegalArgumentException("Percent discount cannot exceed 100");
        }

        Promo promo = new Promo();
        promo.setOrganiserId(organiserId);
        promo.setName(name.trim());
        promo.setType(type);
        promo.setAmountType(amountType);
        promo.setAmount(amount);

        if (type == PromoType.GROUP_DEAL) {
            if (groupSize == null || groupSize < 2) {
                throw new IllegalArgumentException("Group size must be at least 2");
            }
            promo.setGroupSize(groupSize);
            promo.setEndsAt(null);
        } else if (type == PromoType.EARLY_BIRD) {
            if (endsAt == null) {
                throw new IllegalArgumentException("Early bird end date is required");
            }
            promo.setGroupSize(null);
            promo.setEndsAt(endsAt);
        }
        return promo;
    }
}
