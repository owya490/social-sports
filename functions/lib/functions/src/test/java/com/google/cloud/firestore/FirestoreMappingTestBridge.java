package com.google.cloud.firestore;

import java.util.Map;

/**
 * Gives tests the mapper that DocumentReference.set and DocumentSnapshot.toObject use. The mapper is
 * package-private, so this class must stay in its package.
 */
public final class FirestoreMappingTestBridge {
    private FirestoreMappingTestBridge() {
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> toFirestoreMap(Object object) {
        return (Map<String, Object>) CustomClassMapper.convertToPlainJavaTypes(object);
    }

    public static <T> T fromFirestoreMap(Map<String, Object> data, Class<T> clazz) {
        return CustomClassMapper.convertToCustomClass(data, clazz, null);
    }
}
