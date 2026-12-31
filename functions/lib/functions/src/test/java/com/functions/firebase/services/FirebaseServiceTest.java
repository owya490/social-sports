package com.functions.firebase.services;

import static org.junit.Assert.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.util.concurrent.ExecutionException;

import org.junit.Test;

import com.google.api.core.ApiFutures;
import com.google.api.gax.grpc.GrpcStatusCode;
import com.google.api.gax.rpc.AbortedException;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Transaction;

import io.grpc.Status;

public class FirebaseServiceTest {

    @Test
    public void onlyTheRetryingTransactionUnwrapsAnAbortedRead() throws Exception {
        Firestore db = mock(Firestore.class);
        when(db.runTransaction(any())).thenAnswer(call -> {
            Transaction.Function<?> callback = call.getArgument(0);
            try {
                return ApiFutures.immediateFuture(callback.updateCallback(mock(Transaction.class)));
            } catch (Exception e) {
                return ApiFutures.immediateFailedFuture(e);
            }
        });
        AbortedException aborted = new AbortedException(new RuntimeException("Transaction lock timeout"),
                GrpcStatusCode.of(Status.Code.ABORTED), false);
        ExecutionException abortedRead = new ExecutionException(aborted);
        ExecutionException otherRead = new ExecutionException(new IllegalStateException("broken"));
        IllegalArgumentException refusal = new IllegalArgumentException("refused");

        try (var firebase = mockStatic(FirebaseService.class, CALLS_REAL_METHODS)) {
            firebase.when(FirebaseService::getFirestore).thenReturn(db);

            // Firestore retries only an exception that the callback itself throws.
            assertSame(aborted, thrownBy(abortedRead, true));
            assertSame(otherRead, thrownBy(otherRead, true));
            assertSame(refusal, thrownBy(refusal, true));
            assertSame(abortedRead, thrownBy(abortedRead, false));
        }
    }

    private static Exception thrownBy(Exception fromCallback, boolean retrying) {
        Transaction.Function<Object> callback = transaction -> {
            throw fromCallback;
        };
        try {
            if (retrying) {
                FirebaseService.createRetryingFirestoreTransaction(callback);
            } else {
                FirebaseService.createFirestoreTransaction(callback);
            }
        } catch (Exception e) {
            return e;
        }
        throw new AssertionError("Expected the transaction to fail");
    }
}
