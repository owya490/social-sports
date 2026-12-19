package com.functions.emails;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;

import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.entity.StringEntity;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.functions.emails.requests.LoopsRequest;
import com.functions.global.handlers.Global;
import com.functions.utils.JavaUtils;

/**
 * Service for sending emails via Loops.so.
 */
public class EmailClient {
    private static final Logger logger = LoggerFactory.getLogger(EmailClient.class);
    
    private static final String LOOPS_TRANSACTIONAL_URL = "https://app.loops.so/api/v1/transactional";  

    private static final int MAX_RETRIES = 3;
    private static final RequestConfig DELETE_EMAIL_TIMEOUTS = RequestConfig.custom()
            .setConnectTimeout(3_000)
            .setConnectionRequestTimeout(3_000)
            .setSocketTimeout(5_000)
            .build();

    /**
     * Sends an email with retry logic (recommended for production use).
     * 
     * @param templateType The Loops email template type
     * @param email          The recipient email address
     * @param variables      The email template variables
     * @return true if email was sent successfully, false otherwise
     */
    public static boolean sendEmailWithLoopsWithRetries(EmailTemplateType templateType, String email, 
                                                       Map<String, String> variables) {
        if (templateType == null) {
            logger.error("Cannot send email: templateType is null");
            return false;
        }
        return sendEmailWithLoopsWithRetries(templateType.templateId, email, variables);
    }

    /**
     * Sends an email with retry logic using a raw Loops transactional template ID.
     *
     * @param transactionalId The Loops transactional email ID
     * @param email The recipient email address
     * @param variables The email template variables
     * @return true if email was sent successfully, false otherwise
     */
    public static boolean sendEmailWithLoopsWithRetries(String transactionalId, String email,
                                                       Map<String, String> variables) {
        if (transactionalId == null || transactionalId.isBlank()) {
            logger.error("Cannot send email: transactionalId is null or blank");
            return false;
        }

        for (int attempt = 0; attempt < MAX_RETRIES; attempt++) {
            try {
                HttpResponseResult result = sendEmailWithLoops(transactionalId, email, variables);
                int statusCode = result.getStatusCode();
                if (statusCode >= 200 && statusCode < 300) {
                    // if success, return true and don't retry
                    logger.info("Successfully sent email to {} (attempt {}) with status {}", email, attempt + 1, statusCode);
                    return true;
                } else {
                    logger.warn("Failed to send email to {} (attempt {}): Status {} and message {}", 
                           email, attempt + 1, statusCode, result.getMessage());
                }
            } catch (Exception e) {
                logger.warn("Failed to send email to {} (attempt {}/{}): {}", 
                           email, attempt + 1, MAX_RETRIES, e.getMessage(), e);
            }

            // Exponential backoff
            if (attempt < MAX_RETRIES - 1) {
                try {
                    long delay = (long) Math.pow(2, attempt) * 1000;
                    logger.info("Retrying email send to {} after {}ms delay", email, delay);
                    Thread.sleep(delay);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    logger.error("Interrupted while waiting to retry email send");
                    break;
                }
            }
        }

        logger.error("Failed to send email after {} attempts to {}", MAX_RETRIES, email);
        return false;
    }

    /**
     * Sends an email without retry logic (single attempt).
     * 
     * @param transactionalId The Loops transactional email ID
     * @param email          The recipient email address
     * @param variables      The email template variables
     * @throws IOException if the email fails to send
     */
    private static HttpResponseResult sendEmailWithLoops(String transactionalId, String email,
            Map<String, String> variables) throws IOException {
        LoopsRequest request = LoopsRequest.builder()
                .transactionalId(transactionalId)
                .email(email)
                .dataVariables(variables)
                .build();

        String jsonBody = JavaUtils.objectMapper.writeValueAsString(request);
        HttpPost post = createLoopsPost(new StringEntity(jsonBody));

        try (CloseableHttpClient client = HttpClients.createDefault()) {
            return sendLoopsRequest(client, post);
        }
    }

    static boolean sendDeleteEmailWithLoops(String transactionalId, String email, Map<String, ?> variables,
            List<Map<String, String>> attachments, LongSupplier remainingNanos) {
        try {
            LoopsRequest request = LoopsRequest.builder()
                    .transactionalId(transactionalId)
                    .email(email)
                    .dataVariables(variables)
                    .attachments(attachments)
                    .build();
            HttpPost post = createLoopsPost(new StringEntity(
                    JavaUtils.objectMapper.writeValueAsString(request), StandardCharsets.UTF_8));

            // Loops may accept a POST before the client sees a timeout.
            try (CloseableHttpClient client = HttpClients.custom()
                    .setDefaultRequestConfig(DELETE_EMAIL_TIMEOUTS)
                    .disableAutomaticRetries()
                    .disableRedirectHandling()
                    .build()) {
                FutureTask<Integer> send = new FutureTask<>(() -> {
                    try (CloseableHttpResponse response = client.execute(post)) {
                        return response.getStatusLine().getStatusCode();
                    }
                });
                // The HTTP timeouts do not bound DNS lookup or the whole send.
                Thread worker = new Thread(send, "loops-delete-email");
                worker.setDaemon(true);
                if (remainingNanos.getAsLong() <= 0 || Thread.currentThread().isInterrupted()) {
                    return false;
                }
                worker.start();
                try {
                    int status = send.get(remainingNanos.getAsLong(), TimeUnit.NANOSECONDS);
                    return status >= 200 && status < 300;
                } finally {
                    send.cancel(true);
                }
            }
        } catch (TimeoutException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (ExecutionException | IOException e) {
            logger.warn("Loops delete email request failed", e);
            return false;
        }
    }

    private static HttpPost createLoopsPost(StringEntity body) throws IOException {
        String apiKey = Global.getEnv("LOOPS_API_KEY");
        if (apiKey == null) {
            throw new IOException("LOOPS_API_KEY is not set.");
        }
        HttpPost post = new HttpPost(LOOPS_TRANSACTIONAL_URL);
        post.setHeader("Authorization", "Bearer " + apiKey);
        post.setHeader("Content-Type", "application/json");
        post.setEntity(body);
        return post;
    }

    private static HttpResponseResult sendLoopsRequest(CloseableHttpClient client, HttpPost post) throws IOException {
        try (CloseableHttpResponse response = client.execute(post)) {
            HttpResponseResult result = new HttpResponseResult(
                response.getStatusLine().getStatusCode(),
                response.getStatusLine().getReasonPhrase()
            );
            return result;
        } catch (IOException e) {
            logger.error("Failed to send Loops request. Exception: {}", e.getMessage());
            throw e;
        }
    }
}
