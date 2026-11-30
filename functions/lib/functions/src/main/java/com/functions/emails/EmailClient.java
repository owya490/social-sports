package com.functions.emails;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.entity.ContentType;
import org.apache.http.entity.StringEntity;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;
import org.apache.http.util.EntityUtils;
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
    
    private static final String LOOPS_API_KEY = Global.getEnv("LOOPS_API_KEY");
    private static final String LOOPS_TRANSACTIONAL_URL = "https://app.loops.so/api/v1/transactional";  

    private static final int MAX_RETRIES = 3;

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
        if (LOOPS_API_KEY == null) {
            throw new IOException("LOOPS_API_KEY is not set.");
        }

        LoopsRequest request = LoopsRequest.builder()
                .transactionalId(transactionalId)
                .email(email)
                .dataVariables(variables)
                .build();
        
        String jsonBody = JavaUtils.objectMapper.writeValueAsString(request);
        
        try (CloseableHttpClient client = HttpClients.createDefault()) {
            return sendLoopsRequest(client, jsonBody);
        }
    }
    
    /**
     * Sends one Loops request and returns the response body as the result message. Automatic retries are
     * off because a repeated request can send the same email twice.
     *
     * @param jsonBody The Loops request body
     * @throws IOException if the request fails
     */
    static HttpResponseResult sendLoopsRequestOnce(String jsonBody) throws IOException {
        if (LOOPS_API_KEY == null) {
            throw new IOException("LOOPS_API_KEY is not set.");
        }

        HttpPost post = new HttpPost(LOOPS_TRANSACTIONAL_URL);
        post.setHeader("Authorization", "Bearer " + LOOPS_API_KEY);
        post.setEntity(new StringEntity(jsonBody, ContentType.APPLICATION_JSON));

        try (CloseableHttpClient client = HttpClients.custom().disableAutomaticRetries().build();
                CloseableHttpResponse response = client.execute(post)) {
            String body = response.getEntity() == null ? "" : EntityUtils.toString(response.getEntity(), StandardCharsets.UTF_8);
            return new HttpResponseResult(response.getStatusLine().getStatusCode(), body);
        }
    }

    private static HttpResponseResult sendLoopsRequest(CloseableHttpClient client, String jsonBody) throws IOException {
        HttpPost post = new HttpPost(LOOPS_TRANSACTIONAL_URL);
        post.setHeader("Authorization", "Bearer " + LOOPS_API_KEY);
        post.setHeader("Content-Type", "application/json");
        post.setEntity(new StringEntity(jsonBody));

        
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
