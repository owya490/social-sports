package com.functions.stripe.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.functions.global.handlers.Global;
import com.functions.pricing.services.PricingService;
import com.stripe.Stripe;

/**
 * Configuration class for Stripe integration.
 * Handles initialization of Stripe API key and constants.
 */
public class StripeConfig {
    private static final Logger logger = LoggerFactory.getLogger(StripeConfig.class);

    public static final String ERROR_URL = "/error";
    public static final String CURRENCY = "aud";
    public static final int CHECKOUT_SESSION_EXPIRY_SECONDS = 1800; // 30 minutes

    // Stripe fee calculation constants
    private static final int STRIPE_FIXED_FEE_CENTS = 30;
    private static final double STRIPE_PERCENTAGE_FEE = 0.0165; // 1.65%

    // Webhook configuration
    public static final String STRIPE_WEBHOOK_ENDPOINT_SECRET = Global.getEnv("STRIPE_WEBHOOK_ENDPOINT_SECRET");

    private static boolean initialized = false;

    /**
     * Explicitly initializes Stripe configuration with the API key.
     * 
     * @throws IllegalStateException if STRIPE_API_KEY environment variable is not set
     * @throws RuntimeException if initialization fails
     */
    public static void initialize() {
        if (initialized) {
            logger.info("Stripe configuration already initialized");
            return;
        }

        logger.info("Initializing Stripe configuration");

        try {
            String stripeApiKey = Global.getEnv("STRIPE_API_KEY");
            if (stripeApiKey == null || stripeApiKey.isEmpty()) {
                logger.error("STRIPE_API_KEY environment variable is not set");
                throw new IllegalStateException("STRIPE_API_KEY environment variable is not set");
            }
            if (STRIPE_WEBHOOK_ENDPOINT_SECRET == null || STRIPE_WEBHOOK_ENDPOINT_SECRET.isBlank()) {
                logger.error("STRIPE_WEBHOOK_ENDPOINT_SECRET must be set");
                throw new IllegalStateException(
                        "STRIPE_WEBHOOK_ENDPOINT_SECRET must be set");
            }
            Stripe.apiKey = stripeApiKey;
            initialized = true;
            logger.info("Stripe API key initialized successfully");
        } catch (Exception e) {
            logger.error("Failed to initialize Stripe configuration", e);
            throw new RuntimeException("Failed to initialize Stripe configuration", e);
        }
    }

    /**
     * Calculates the Stripe fee for a given price.
     * Stripe fee is 30c + 1.65% of total price.
     * 
     * @param priceInCents The price in cents
     * @return The Stripe fee in cents
     */
    public static long calculateStripeFee(long priceInCents, String organiserId) {
        if (!PricingService.isSportsHubFeeExempt(organiserId)) {
            long fee = (long) Math.ceil(STRIPE_FIXED_FEE_CENTS
                    + (priceInCents * (STRIPE_PERCENTAGE_FEE + PricingService.SPORTSHUB_FEE_PERCENTAGE)));
            logger.info("Organiser {} is subject to SportHub fee. Adding {} to the fee percentage. Dynamic fee is {}",
                    organiserId, PricingService.SPORTSHUB_FEE_PERCENTAGE, fee);
            return fee;
        }
        return (long) Math.ceil(STRIPE_FIXED_FEE_CENTS + (priceInCents * STRIPE_PERCENTAGE_FEE));
    }
}
