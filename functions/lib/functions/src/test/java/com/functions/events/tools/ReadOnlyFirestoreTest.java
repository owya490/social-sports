package com.functions.events.tools;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.Test;

import com.google.api.core.ApiFutures;
import com.google.cloud.firestore.BulkWriter;
import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Query;
import com.google.cloud.firestore.Transaction;
import com.google.cloud.firestore.WriteBatch;

public class ReadOnlyFirestoreTest {
    @Test
    public void exposesOnlyAllowedReadMethodsAndData() {
        assertReadOnlyApi(ReadOnlyFirestore.class,
                Set.of("get/1", "getAll/1", "stream/1", "streamWhereEqualTo/3", "streamWhereStringFieldExists/2",
                        "listCollectionIds/1", "close/0"));
        assertReadOnlyApi(ReadOnlyFirestore.Document.class,
                Set.of("id/0", "path/0", "string/1", "timestamp/1", "schedule/0", "template/0"));
    }

    @Test
    public void refusesReferenceFieldsEvenInsideNestedData() {
        Firestore db = mock(Firestore.class);
        DocumentReference document = mock(DocumentReference.class);
        DocumentSnapshot snapshot = mock(DocumentSnapshot.class);
        Map<String, Object> data = Map.of("schedule", List.of(Map.of("reference", document)));
        when(db.document("series/one")).thenReturn(document);
        when(document.get()).thenReturn(ApiFutures.immediateFuture(snapshot));
        when(snapshot.exists()).thenReturn(true);
        when(snapshot.get("schedule")).thenReturn(data.get("schedule"));
        when(snapshot.getData()).thenReturn(data);

        ReadOnlyFirestore.Document result = new ReadOnlyFirestore(db).get("series/one").orElseThrow();
        assertNull(result.string("schedule"));
        assertNull(result.timestamp("schedule"));
        List<Runnable> reads = List.of(result::schedule, result::template);
        for (Runnable read : reads) {
            try {
                read.run();
                fail("A read exposed a document reference");
            } catch (IllegalStateException expected) {
                assertEquals("Document contains a Firestore reference field", expected.getMessage());
            }
        }
    }

    private static void assertReadOnlyApi(Class<?> type, Set<String> allowed) {
        Set<Class<?>> forbidden = Set.of(Firestore.class, DocumentReference.class, CollectionReference.class,
                DocumentSnapshot.class, Query.class, Transaction.class, WriteBatch.class, BulkWriter.class);
        List<Method> methods = Arrays.stream(type.getMethods())
                .filter(method -> method.getDeclaringClass() != Object.class).toList();
        assertEquals(allowed, methods.stream().map(method -> method.getName() + "/" + method.getParameterCount())
                .collect(Collectors.toSet()));
        for (Method method : methods) {
            for (Class<?> returnType : forbidden) {
                assertFalse(method.toString(), returnType.isAssignableFrom(method.getReturnType())
                        || method.getGenericReturnType().getTypeName().contains(returnType.getName()));
            }
        }
    }
}
