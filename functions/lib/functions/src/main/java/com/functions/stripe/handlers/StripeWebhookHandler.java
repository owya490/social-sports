package com.functions.stripe.handlers;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.functions.fulfilment.services.StripeCheckoutCompletion;
import com.functions.global.handlers.Global;
import com.functions.stripe.config.StripeConfig;
import com.functions.stripe.services.StripeService;
import com.functions.stripe.services.WebhookService;
import com.functions.utils.JavaUtils;
import com.google.cloud.functions.HttpRequest;
import com.google.cloud.functions.HttpResponse;
import com.stripe.exception.SignatureVerificationException;
import com.stripe.model.Event;
import com.stripe.model.checkout.Session;
import com.stripe.net.Webhook;

/**
 * Handler for processing Stripe webhook events received by the dedicated webhook endpoint.
 */
public class StripeWebhookHandler {
    private static final Logger logger = LoggerFactory.getLogger(StripeWebhookHandler.class);
    
    private static final Set<String> IGNORED_EVENT_IDS = Set.of("evt_1SAvvn05pkiJLNbsHt1mHThW");
    private static final String SPORTSHUB_URL_DOMAIN = "sportshub";
    static final int MAX_PAYLOAD_SIZE = 1024 * 1024; // 1MB max payload size
    
    /**
     * Processes a Stripe webhook request.
     */
    public static void handleWebhook(HttpRequest request, HttpResponse response) {
        String uuid = UUID.randomUUID().toString();
        logger.info("[Webhook-{}] Received webhook request", uuid);
        
        // Handle GET requests (health checks from GCP/Firebase)
        if ("GET".equalsIgnoreCase(request.getMethod())) {
            logger.warn("[Webhook-{}] Received GET request to webhook endpoint. Returning 200 without processing.", uuid);
            response.setStatusCode(200);
            return;
        }
        
        if (!"POST".equalsIgnoreCase(request.getMethod())) {
            logger.error("[Webhook-{}] Received non-POST request: {}", uuid, request.getMethod());
            response.setStatusCode(405);
            return;
        }
        
        
        if (StripeConfig.STRIPE_WEBHOOK_ENDPOINT_SECRET == null || StripeConfig.STRIPE_WEBHOOK_ENDPOINT_SECRET.isEmpty()) {
            logger.error("[Webhook-{}] Webhook endpoint secret is not configured", uuid);
            response.setStatusCode(500);
            return;
        }
        
        // Get the request body with size limit to prevent DOS attacks
        String payload;
        try (InputStream inputStream = request.getInputStream()) {
            payload = readPayload(inputStream, request.getContentLength());
            if (payload.isEmpty()) {
                logger.error("[Webhook-{}] Request body is empty", uuid);
                response.setStatusCode(400);
                return;
            }
        } catch (PayloadTooLargeException e) {
            logger.error("[Webhook-{}] Request payload exceeds maximum size limit of {} bytes",
                    uuid, MAX_PAYLOAD_SIZE);
            response.setStatusCode(413);
            return;
        } catch (Exception e) {
            logger.error("[Webhook-{}] Failed to read request body: {}", uuid, e.getMessage());
            response.setStatusCode(400);
            return;
        }
        
        String sigHeader = request.getFirstHeader("Stripe-Signature").orElse(null);
        if (sigHeader == null || sigHeader.isBlank()) {
            logger.error("[Webhook-{}] Request headers did not contain valid Stripe-Signature", uuid);
            response.setStatusCode(401); // Unauthorized
            return;
        }
        
        Event event;
        try {
            event = Webhook.constructEvent(payload, sigHeader, StripeConfig.STRIPE_WEBHOOK_ENDPOINT_SECRET);
        } catch (SignatureVerificationException e) {
            logger.error("[Webhook-{}] SECURITY: Invalid webhook signature - possible spoofing attempt", uuid);
            response.setStatusCode(401); // Unauthorized
            return;
        } catch (Exception e) {
            logger.error("[Webhook-{}] Failed to parse webhook payload: {}", uuid, e.getMessage());
            response.setStatusCode(400);
            return;
        }
        
        logger.info("[Webhook-{}] Verified webhook signature successfully: type={}, eventId={}", 
                   uuid, event.getType(), event.getId());
        
        // Validate event ID format (Stripe event IDs start with evt_)
        String eventId = event.getId();
        if (eventId == null || !eventId.startsWith("evt_")) {
            logger.error("[Webhook-{}] Invalid event ID format: {}", uuid, eventId);
            response.setStatusCode(400);
            return;
        }
        
        // Check if this is an ignored event
        if (IGNORED_EVENT_IDS.contains(eventId)) {
            logger.info("[Webhook-{}] Ignoring event {}", uuid, eventId);
            response.setStatusCode(200);
            return;
        }
        // Route based on event type
        String eventType = event.getType();
        boolean success = false;
        
        switch (eventType) {
            case "checkout.session.completed":
            case "checkout.session.expired":
                success = handleCheckout(uuid, event);
                break;
            case "payment_intent.canceled":
                success = handlePaymentIntentCanceled(uuid, event);
                break;
            default:
                logger.error("[Webhook-{}] Stripe sent a webhook request which does not match any handled events. " +
                            "eventType={}, eventId={}", uuid, eventType, event.getId());
                // We intentionally acknowledge unhandled event types so Stripe does not keep retrying
                // events that this endpoint is not meant to process.
                response.setStatusCode(200);
                return;
        }
        
        if (success) {
            response.setStatusCode(200);
        } else {
            response.setStatusCode(500);
        }
    }
    
    static boolean handleCheckout(String uuid, Event event) {
        String id = extractObjectIdFromEvent(event, uuid);
        String account = event.getAccount();
        if (id == null || account == null || account.isBlank()) {
            logger.error("[Webhook-{}] Missing checkout ID or account for event {}", uuid, event.getId());
            return false;
        }
        try {
            Session checkout = StripeService.retrieveCheckout(id, account);
            if (!shouldIgnoreNonSportsHubCheckoutEvent(uuid, event, checkout)) {
                StripeCheckoutCompletion.settle(checkout, account);
            }
            return true;
        } catch (Exception e) {
            logger.error("[Webhook-{}] Failed to settle checkout {}", uuid, id, e);
            return false;
        }
    }

    /**
     * Handles payment_intent.canceled webhook event.
     */
    private static boolean handlePaymentIntentCanceled(String uuid, Event event) {
        logger.info("[Webhook-{}] Processing payment_intent.canceled for event {}", uuid, event.getId());

        String paymentIntentId = extractObjectIdFromEvent(event, uuid);
        if (paymentIntentId == null || paymentIntentId.isBlank()) {
            logger.error("[Webhook-{}] Unable to retrieve payment intent ID from event {}", uuid, event.getId());
            return false;
        }

        try {
            String sessionId = JavaUtils.objectMapper.readTree(event.getDataObjectDeserializer().getRawJson())
                    .path("metadata").path("fulfilmentSessionId").asText(null);
            return WebhookService.fulfilmentWorkflowOnPaymentIntentCanceled(paymentIntentId, sessionId);
        } catch (Exception e) {
            logger.error("[Webhook-{}] Failed to read cancellation {}", uuid, paymentIntentId, e);
            return false;
        }
    }

    /**
     * Extracts the Stripe object id from an event payload.
     */
    private static String extractObjectIdFromEvent(Event event, String uuid) {
        try {
            String rawJson = event.getDataObjectDeserializer().getRawJson();
            if (rawJson != null && !rawJson.isBlank()) {
                String id = JavaUtils.objectMapper.readTree(rawJson).path("id").asText(null);
                if (id != null && !id.isBlank()) {
                    return id;
                }
            }
        } catch (Exception e) {
            logger.error("[Webhook-{}] Failed extracting event object ID for event {}: {}",
                    uuid, event.getId(), e.getMessage());
        }
        return null;
    }

    private static boolean shouldIgnoreNonSportsHubCheckoutEvent(String uuid, Event event, Session session) {
        String projectName = Global.getEnv("PROJECT_NAME");
        logger.info("[Webhook-{}] Project name: {}", uuid, projectName);
        boolean isProd = "socialsportsprod".equals(projectName);
        if (!isProd) {
            // Dev should accept all Stripe test events so local/dev verification remains straightforward.
            return false;
        }

        String successUrl = session.getSuccessUrl() != null ? session.getSuccessUrl().toLowerCase() : "";
        String cancelUrl = session.getCancelUrl() != null ? session.getCancelUrl().toLowerCase() : "";
        if (!successUrl.contains(SPORTSHUB_URL_DOMAIN) && !cancelUrl.contains(SPORTSHUB_URL_DOMAIN)) {
            logger.info("[Webhook-{}] Ignoring non-SPORTSHUB checkout event. eventId={}, successUrl={}, cancelUrl={}",
                    uuid, event.getId(), successUrl, cancelUrl);
            return true;
        }
        return false;
    }

    static String readPayload(InputStream inputStream, long contentLength)
            throws IOException, PayloadTooLargeException {
        if (contentLength > MAX_PAYLOAD_SIZE) {
            throw new PayloadTooLargeException();
        }

        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int totalBytesRead = 0;
        int currentBytesRead;

        while ((currentBytesRead = inputStream.read(buffer)) != -1) {
            totalBytesRead += currentBytesRead;
            if (totalBytesRead > MAX_PAYLOAD_SIZE) {
                throw new PayloadTooLargeException();
            }
            outputStream.write(buffer, 0, currentBytesRead);
        }

        return outputStream.toString(StandardCharsets.UTF_8);
    }

    static final class PayloadTooLargeException extends IOException {
        private static final long serialVersionUID = 1L;
    }
}
