package com.functions.fulfilment.models.fulfilmentSession;

import static com.functions.utils.JavaUtils.objectMapper;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.functions.events.models.EventData;
import com.functions.fulfilment.models.fulfilmentEntities.DelayedStripeFulfilmentEntity;
import com.functions.fulfilment.models.fulfilmentEntities.DetailsFulfilmentEntity;
import com.functions.fulfilment.models.fulfilmentEntities.EndFulfilmentEntity;
import com.functions.fulfilment.models.fulfilmentEntities.FormsFulfilmentEntity;
import com.functions.fulfilment.models.fulfilmentEntities.FulfilmentEntity;
import com.functions.fulfilment.models.fulfilmentEntities.FulfilmentEntityType;
import com.functions.fulfilment.models.fulfilmentEntities.PyngFulfilmentEntity;
import com.functions.fulfilment.models.fulfilmentEntities.StripeFulfilmentEntity;
import com.functions.fulfilment.models.fulfilmentEntities.WaitlistFulfilmentEntity;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.annotation.DocumentId;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

@Data
@SuperBuilder(toBuilder = true)
@NoArgsConstructor(force = true, access = AccessLevel.PRIVATE)
@AllArgsConstructor
public abstract class FulfilmentSession {
    /**
     * Firestore document ID
     */
    @DocumentId
    private String id;

    /**
     * Store the type of FulfilmentSession for the purpose of deserialisation from Firebase so we
     * know which concrete class to instantiate. Unfortunately, Firebase does not support
     * polymorphism directly.
     */
    private FulfilmentSessionType type;

    private Timestamp fulfilmentSessionStartTime;
    private EventData eventData;
    /**
     * Map of FulfilmentEntityIds to FulfilmentEntity objects.
     */
    private Map<String, FulfilmentEntity> fulfilmentEntityMap;
    /**
     * List of FulfilmentEntityIds specifying their order in the fulfilment session workflow.
     */
    private List<String> fulfilmentEntityIds;
    /**
     * Starts false. Becomes true when the session is frozen and sent to the fulfilment queue in the end step.
     */
    @Builder.Default
    private Boolean isFulfilmentSessionCrystalised = false;

    private FulfilmentSessionStatus status;
    private String purchaserEmail;
    private String purchaserName;

    public abstract Integer getPrice();

    /** Overridden by paid checkout session subclasses; null for sessions without pricing (e.g. waitlist). */
    public Integer getDiscount() {
        return null;
    }

    private static final Logger logger = LoggerFactory.getLogger(FulfilmentSession.class);

    /**
     * This method handles the deserialization of FulfilmentSession from a Firestore
     * DocumentSnapshot.
     * <p>
     * Firestore deserialization can't take advantage of java polymorphism - when deserializing a
     * list of abstract FulfilmentEntity class, it will not know which concrete class to
     * instantiate.
     */
    public static FulfilmentSession fromFirestore(DocumentSnapshot snapshot) {
        // Read the fulfilmentEntityMap directly from Firestore
        Map<String, Object> rawEntityMap =
                (Map<String, Object>) snapshot.get("fulfilmentEntityMap");
        if (rawEntityMap == null) {
            throw new IllegalArgumentException(
                    "fulfilmentEntityMap is missing in Firestore document");
        }
        Map<String, FulfilmentEntity> entityMap = new HashMap<>();

        for (Map.Entry<String, Object> entry : rawEntityMap.entrySet()) {
            String entityId = entry.getKey();

            Map<String, Object> entityData = (Map<String, Object>) entry.getValue();
            if (entityData == null) {
                throw new IllegalArgumentException("Entity data is null for entityId: " + entityId);
            }

            try {
                // Convert the map to JSON string, then deserialize using Jackson
                String json = objectMapper.writeValueAsString(entityData);
                FulfilmentEntityType type =
                        FulfilmentEntityType.valueOf((String) entityData.get("type"));

                FulfilmentEntity entity;
                switch (type) {
                    case STRIPE:
                        entity = objectMapper.readValue(json, StripeFulfilmentEntity.class);
                        break;
                    case DELAYED_STRIPE:
                        entity = objectMapper.readValue(json, DelayedStripeFulfilmentEntity.class);
                        break;
                    case FORMS:
                        entity = objectMapper.readValue(json, FormsFulfilmentEntity.class);
                        break;
                    case WAITLIST:
                        entity = objectMapper.readValue(json, WaitlistFulfilmentEntity.class);
                        break;
                    case END:
                        entity = objectMapper.readValue(json, EndFulfilmentEntity.class);
                        break;
                    case PYNG:
                        entity = objectMapper.readValue(json, PyngFulfilmentEntity.class);
                        break;
                    case DETAILS:
                        entity = objectMapper.readValue(json, DetailsFulfilmentEntity.class);
                        break;
                    default:
                        throw new IllegalArgumentException(
                                "Unknown FulfilmentEntity type: " + entityData.get("type"));
                }

                entityMap.put(entityId, entity);
            } catch (Exception e) {
                logger.error("Failed to deserialize FulfilmentEntity: {}", entityData, e);
            }
        }

        // Read the fulfilmentEntityIds directly from Firestore
        List<String> entityIds = (List<String>) snapshot.get("fulfilmentEntityIds");
        if (entityIds == null) {
            throw new IllegalArgumentException(
                    "fulfilmentEntityIds is missing in Firestore document");
        }

        // Get the session type from Firestore
        FulfilmentSessionType sessionType =
                FulfilmentSessionType.valueOf((String) snapshot.get("type"));

        Integer numTickets = getInteger(snapshot, "numTickets");
        Integer price = getInteger(snapshot, "price");
        Integer discount = getInteger(snapshot, "discount");
        FulfilmentSessionStatus status = status(snapshot.getString("status"));
        String purchaserEmail = snapshot.getString("purchaserEmail");
        String purchaserName = snapshot.getString("purchaserName");
        boolean isFulfilmentSessionCrystalised = Boolean.TRUE.equals(
                snapshot.getBoolean("isFulfilmentSessionCrystalised"));

        // Create the appropriate session type
        switch (sessionType) {
            case CHECKOUT:
                return CheckoutFulfilmentSession.builder()
                        .id(snapshot.getId())
                        .stripeMetadata(objectMapper.convertValue(snapshot.get("stripeMetadata"), StripeMetadata.class))
                        .eventData(objectMapper.convertValue(snapshot.get("eventData"),
                                EventData.class))
                        .fulfilmentSessionStartTime(
                                snapshot.getTimestamp("fulfilmentSessionStartTime"))
                        .fulfilmentEntityMap(entityMap).fulfilmentEntityIds(entityIds)
                        .numTickets(numTickets)
                        .eventTicketTypeId(snapshot.getString("eventTicketTypeId"))
                        .eventTicketTypeName(snapshot.getString("eventTicketTypeName"))
                        .price(price)
                        .discount(discount)
                        .status(status)
                        .purchaserEmail(purchaserEmail)
                        .purchaserName(purchaserName)
                        .isFulfilmentSessionCrystalised(isFulfilmentSessionCrystalised)
                        .build();
            case BOOKING_APPROVAL:
                return BookingApprovalFulfilmentSession.builder()
                        .id(snapshot.getId())
                        .stripeMetadata(objectMapper.convertValue(snapshot.get("stripeMetadata"), StripeMetadata.class))
                        .eventData(objectMapper.convertValue(snapshot.get("eventData"),
                                EventData.class))
                        .fulfilmentSessionStartTime(
                                snapshot.getTimestamp("fulfilmentSessionStartTime"))
                        .fulfilmentEntityMap(entityMap).fulfilmentEntityIds(entityIds)
                        .numTickets(numTickets)
                        .eventTicketTypeId(snapshot.getString("eventTicketTypeId"))
                        .eventTicketTypeName(snapshot.getString("eventTicketTypeName"))
                        .price(price)
                        .discount(discount)
                        .status(status)
                        .purchaserEmail(purchaserEmail)
                        .purchaserName(purchaserName)
                        .isFulfilmentSessionCrystalised(isFulfilmentSessionCrystalised)
                        .build();
            case WAITLIST:
                return WaitlistFulfilmentSession.builder()
                        .eventData(objectMapper.convertValue(snapshot.get("eventData"),
                            EventData.class))
                        .fulfilmentSessionStartTime(
                            snapshot.getTimestamp("fulfilmentSessionStartTime"))
                        .fulfilmentEntityMap(entityMap).fulfilmentEntityIds(entityIds)
                        .numTickets(numTickets)
                        .eventTicketTypeId(snapshot.getString("eventTicketTypeId"))
                        .price(price)
                        .status(status)
                        .purchaserEmail(purchaserEmail)
                        .purchaserName(purchaserName)
                        .isFulfilmentSessionCrystalised(isFulfilmentSessionCrystalised)
                        .build();
            case PYNG_CHECKOUT:
                PyngMetadata pyngMetadata = null;
                if (snapshot.get("pyngMetadata") != null) {
                    pyngMetadata = objectMapper.convertValue(snapshot.get("pyngMetadata"), PyngMetadata.class);
                }
                return PyngCheckoutFulfilmentSession.builder()
                        .id(snapshot.getId())
                        .eventData(objectMapper.convertValue(snapshot.get("eventData"),
                                EventData.class))
                        .fulfilmentSessionStartTime(
                                snapshot.getTimestamp("fulfilmentSessionStartTime"))
                        .fulfilmentEntityMap(entityMap).fulfilmentEntityIds(entityIds)
                        .numTickets(numTickets)
                        .eventTicketTypeId(snapshot.getString("eventTicketTypeId"))
                        .eventTicketTypeName(snapshot.getString("eventTicketTypeName"))
                        .price(price)
                        .discount(discount)
                        .pyngMetadata(pyngMetadata)
                        .status(status)
                        .purchaserEmail(purchaserEmail)
                        .purchaserName(purchaserName)
                        .isFulfilmentSessionCrystalised(isFulfilmentSessionCrystalised)
                        .build();
            default:
                throw new IllegalArgumentException(
                        "Unknown FulfilmentSession type: " + sessionType);
        }
    }

    public static FulfilmentSession fromJson(String json) throws IOException {
        return FulfilmentSessionParser.parse(json);
    }

    /**
     * Firestore stores integers as longs and does not distinguish the two.
     */
    private static Integer getInteger(DocumentSnapshot snapshot, String field) {
        Long value = snapshot.getLong(field);
        return value == null ? null : value.intValue();
    }

    private static FulfilmentSessionStatus status(String value) {
        return value == null || value.isBlank() ? null : FulfilmentSessionStatus.valueOf(value);
    }
}
