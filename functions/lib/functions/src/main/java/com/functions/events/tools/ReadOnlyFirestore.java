package com.functions.events.tools;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

import javax.annotation.Nullable;

import com.google.api.core.ApiFuture;
import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.QuerySnapshot;

/**
 * The only Firestore access of the dry run. It can get, list and stream documents and nothing else:
 * it has no write method, and it never returns a reference, a snapshot or the client, so no caller can
 * reach a write method through it.
 */
public final class ReadOnlyFirestore implements AutoCloseable {
    private static final long TIMEOUT_SECONDS = 120;
    // Firestore allows at most 100 documents in one batched read in practice; smaller is safer.
    private static final int BATCH_SIZE = 100;

    private final Firestore firestore;

    public ReadOnlyFirestore(Firestore firestore) {
        this.firestore = firestore;
    }

    /** A document as read. It exposes data only. */
    public static final class Document {
        private final DocumentSnapshot snapshot;

        private Document(DocumentSnapshot snapshot) {
            this.snapshot = snapshot;
        }

        public String id() {
            return snapshot.getId();
        }

        public String path() {
            return snapshot.getReference().getPath();
        }

        @Nullable
        public Object get(String field) {
            return snapshot.get(field);
        }

        @Nullable
        public <T> T get(String field, Class<T> type) {
            return snapshot.get(field, type);
        }

        @Nullable
        public <T> T toObject(Class<T> type) {
            return snapshot.toObject(type);
        }

        @Nullable
        public Map<String, Object> data() {
            return snapshot.getData();
        }
    }

    public Optional<Document> get(String documentPath) {
        DocumentSnapshot snapshot = await(firestore.document(documentPath).get());
        return snapshot.exists() ? Optional.of(new Document(snapshot)) : Optional.empty();
    }

    /** The documents that exist among {@code documentPaths}, read in batches. */
    public List<Document> getAll(List<String> documentPaths) {
        List<Document> documents = new ArrayList<>();
        for (int start = 0; start < documentPaths.size(); start += BATCH_SIZE) {
            DocumentReference[] references = documentPaths
                    .subList(start, Math.min(start + BATCH_SIZE, documentPaths.size())).stream()
                    .map(firestore::document)
                    .toArray(DocumentReference[]::new);
            for (DocumentSnapshot snapshot : await(firestore.getAll(references))) {
                if (snapshot.exists()) {
                    documents.add(new Document(snapshot));
                }
            }
        }
        return documents;
    }

    public Stream<Document> stream(String collectionPath) {
        return documents(firestore.collection(collectionPath).get());
    }

    public Stream<Document> streamWhereEqualTo(String collectionPath, String field, Object value) {
        return documents(firestore.collection(collectionPath).whereEqualTo(field, value).get());
    }

    /** Documents whose {@code field} holds a string. */
    public Stream<Document> streamWhereStringFieldExists(String collectionPath, String field) {
        return documents(firestore.collection(collectionPath).whereGreaterThanOrEqualTo(field, "").get());
    }

    /** The IDs of the subcollections of a document. */
    public List<String> listCollectionIds(String documentPath) {
        List<String> ids = new ArrayList<>();
        for (CollectionReference collection : firestore.document(documentPath).listCollections()) {
            ids.add(collection.getId());
        }
        return ids;
    }

    @Override
    public void close() throws Exception {
        firestore.close();
    }

    private static Stream<Document> documents(ApiFuture<QuerySnapshot> query) {
        return await(query).getDocuments().stream().map(Document::new);
    }

    private static <T> T await(ApiFuture<T> future) {
        try {
            return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while reading Firestore", e);
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException("Firestore read failed", e);
        }
    }
}
