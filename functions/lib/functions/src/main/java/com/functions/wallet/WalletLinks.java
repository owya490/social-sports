package com.functions.wallet;

import com.functions.global.handlers.Global;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.LoggerFactory;

public record WalletLinks(String orderLink, String appleWalletLink, String googleWalletLink) {
    private static final String SECRET = "WALLET_LINK_SIGNING_SECRET";

    private static boolean configured(String... keys) {
        for (String key : keys) {
            String value = Global.getEnv(key);
            if (value == null || value.isBlank()) return false;
        }
        return true;
    }

    public static Optional<WalletLinks> forOrder(String orderId, String orderLink) {
        try {
            if (!configured("PROJECT_NAME", SECRET) || Global.getEnv(SECRET).length() < 32) return Optional.empty();
            String endpoint = "https://australia-southeast1-" + Global.getEnv("PROJECT_NAME")
                    + ".cloudfunctions.net/walletPassEndpoint";
            String token = sign(orderId);
            String url = endpoint + "?orderId=" + orderId + "&token=" + token;
            return Optional.of(new WalletLinks(orderLink + "#wallet=" + token,
                    url + "&platform=apple", url + "&platform=google"));
        } catch (RuntimeException e) {
            LoggerFactory.getLogger(WalletLinks.class).warn("Skipped wallet links for order {}", orderId);
            return Optional.empty();
        }
    }

    private static String sign(String orderId) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(Global.getEnv(SECRET).getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] signature = mac.doFinal(orderId.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(signature);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    enum Validation {
        VALID, INVALID_ORDER_ID, INVALID_PLATFORM, INVALID_TOKEN_FORMAT,
        MISSING_PROJECT_NAME, MISSING_SIGNING_SECRET, SHORT_SIGNING_SECRET,
        SIGNATURE_MISMATCH, SIGNING_ERROR
    }

    static Validation validate(String orderId, String platform, String token) {
        if (orderId == null || !orderId.matches("[A-Za-z0-9_-]{10,128}")) return Validation.INVALID_ORDER_ID;
        if (!("apple".equals(platform) || "google".equals(platform))) return Validation.INVALID_PLATFORM;
        if (token == null || !token.matches("[A-Za-z0-9_-]{43}")) return Validation.INVALID_TOKEN_FORMAT;
        if (!configured("PROJECT_NAME")) return Validation.MISSING_PROJECT_NAME;
        if (!configured(SECRET)) return Validation.MISSING_SIGNING_SECRET;
        if (Global.getEnv(SECRET).length() < 32) return Validation.SHORT_SIGNING_SECRET;
        try {
            return MessageDigest.isEqual(sign(orderId).getBytes(StandardCharsets.US_ASCII),
                    token.getBytes(StandardCharsets.US_ASCII)) ? Validation.VALID : Validation.SIGNATURE_MISMATCH;
        } catch (RuntimeException e) {
            return Validation.SIGNING_ERROR;
        }
    }

    static boolean valid(String orderId, String platform, String token) {
        return validate(orderId, platform, token) == Validation.VALID;
    }
}
