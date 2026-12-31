package com.functions.firebase.services;

import static com.functions.utils.JavaUtils.objectMapper;

import java.io.FileInputStream;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.functions.global.handlers.Global;
import com.google.api.core.ApiFuture;
import com.google.api.gax.rpc.AbortedException;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Transaction;
import com.google.cloud.logging.Logging;
import com.google.cloud.logging.LoggingOptions;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.cloud.FirestoreClient;
import com.posthog.java.PostHog;

import lombok.Getter;

public class FirebaseService {

    public static class CollectionPaths {
        public static final String EVENTS = "Events";
        public static final String ACTIVE = "Active";
        public static final String INACTIVE = "InActive";
        public static final String PRIVATE = "Private";
        public static final String PUBLIC = "Public";
        public static final String USERS = "Users";
        public static final String USERNAMES = "Usernames";
        public static final String METADATA = "Metadata";
        public static final String EVENTS_METADATA = "EventsMetadata";
        public static final String DELETED_EVENTS = "DeletedEvents";
        public static final String RECURRING_EVENTS = "RecurringEvents";
        public static final String PROMOTIONS = "Promotions";
        public static final List<String> EVENT_PATHS = List.of(
                "Events/Active/Public",
                "Events/Active/Private",
                "Events/InActive/Public",
                "Events/InActive/Private");
        public static final String FULFILMENT_SESSIONS_ROOT_PATH = "FulfilmentSessions";
        public static final String ARCHIVED_FULFILMENT_SESSIONS_ROOT_PATH = "ArchivedFulfilmentSessions";
        public static final String ERROR_ALERT_DEDUP = "ErrorAlertDedup";
        public static final String TICKETS = "Tickets";
        public static final String ORDERS = "Orders";
        public static final String ATTENDEES = "Attendees";
        public static final String TEMP_FORM_RESPONSE_PATH = "Forms/FormResponses/Temp";
        public static final String SUBMITTED_FORM_RESPONSE_PATH = "Forms/FormResponses/Submitted";
        public static final List<String> FORM_RESPONSE_PATHS = List.of(
                SUBMITTED_FORM_RESPONSE_PATH,
                TEMP_FORM_RESPONSE_PATH);
    }

    public static final String REGION = "australia-southeast1";

    private static final Logger logger = LoggerFactory.getLogger(FirebaseService.class);

    private static Firestore db;
    @Getter
    private static Logging logging;
    @Getter
    private static String posthogApiKey;
    private static String posthogHost;
    @Getter
    private static String firebaseProject;
    @Getter
    private static PostHog posthog;

    static {
        try {
            if (FirebaseApp.getApps().isEmpty()) {
                initialize();
            }
        } catch (Exception e) {
            logger.error("Error initializing FirebaseService: " + e.getMessage());
        }
    }

    /**
     * Triggers this class's static initializer, which is what creates the default
     * FirebaseApp.
     * <p>
     * Callers that use the Firebase Admin SDK without going through Firestore --
     * notably {@code FirebaseAuth.getInstance()} in AuthService -- must call this
     * first. Otherwise, on a cold instance whose first request is an authenticated
     * one, no code has loaded this class yet and FirebaseAuth.getInstance() fails
     * with "FirebaseApp with name [DEFAULT] doesn't exist".
     */
    public static void ensureInitialized() {
        // Intentionally empty: invoking any static member forces class
        // initialization, which runs the static block above.
    }

    private static void initialize() throws Exception {
        String credentialsPath = "functions_key.json";
        posthogApiKey = Global.getEnv("POSTHOG_API_KEY");
        posthogHost = "https://app.posthog.com";
        firebaseProject = Global.getEnv("PROJECT_NAME");

        if (firebaseProject == null) {
            logger.error("Firebase project name is not set in the environment variables.");
            throw new Exception("Firebase project name is not set in the environment variables.");
        }

        FileInputStream serviceAccount = new FileInputStream(credentialsPath);
        FirebaseOptions options = FirebaseOptions.builder()
                .setCredentials(GoogleCredentials.fromStream(serviceAccount))
                .setProjectId(firebaseProject)
                .build();
        boolean hasBeenInitialised = false;
        List<FirebaseApp> firebaseApps = FirebaseApp.getApps();
        for (FirebaseApp app : firebaseApps) {
            if (app.getName().equals(FirebaseApp.DEFAULT_APP_NAME)) {
                hasBeenInitialised = true;
            }
        }
        if (!hasBeenInitialised) {
            FirebaseApp.initializeApp(options);
        }

        if (FirebaseApp.getApps().isEmpty()) {
            throw new Exception("Firebase not initialized");
        }
        db = FirestoreClient.getFirestore();
        logging = LoggingOptions.getDefaultInstance().getService();

        posthog = new PostHog.Builder(posthogApiKey).host(posthogHost).build();
    }

    public static Firestore getFirestore() {
        return db;
    }

    /**
     * As {@link #createFirestoreTransaction}, but Firestore also retries the callback when lock
     * contention aborts a read in it. Such a read throws an ExecutionException, and Firestore retries
     * only an ApiException that the callback throws itself. The callback must be safe to run again.
     */
    public static <T> T createRetryingFirestoreTransaction(Transaction.Function<T> consumer) throws Exception {
        return createFirestoreTransaction(transaction -> {
            try {
                return consumer.updateCallback(transaction);
            } catch (ExecutionException e) {
                if (e.getCause() instanceof AbortedException aborted) {
                    throw aborted;
                }
                throw e;
            }
        });
    }

    public static <T> T createFirestoreTransaction(Transaction.Function<T> consumer) throws Exception {
        Firestore db = FirebaseService.getFirestore();
        ApiFuture<T> futureTransaction = db.runTransaction(consumer);
        try {
            // Wait for the transaction to complete
            T result = futureTransaction.get(30, TimeUnit.SECONDS);
            logger.info("Transaction completed with result: " + result);
            return result;
        } catch (ExecutionException e) {
            // Unwrap the ExecutionException to expose the original exception
            // This allows specific exception handlers (e.g., CheckoutVacancyException) to catch it
            Throwable cause = e.getCause();
            if (cause instanceof Exception) {
                throw (Exception) cause;
            }
            throw e;
        }
    }
}
