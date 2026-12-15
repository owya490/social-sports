package com.functions.wallet;

import com.functions.global.handlers.Global;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentSnapshot;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.LoggerFactory;

public final class WalletLinks {
    private static final String SECRET = "WALLET_LINK_SIGNING_SECRET";

    private static boolean configured(String... keys) {
        for (String key : keys) {
            String value = Global.getEnv(key);
            if (value == null || value.isBlank()) return false;
        }
        return true;
    }

    private static String providers() {
        String apple = configured("APPLE_WALLET_PASS_TYPE_ID", "APPLE_WALLET_TEAM_ID",
                "APPLE_WALLET_CERT_P12_BASE64", "APPLE_WALLET_CERT_PASSWORD", "APPLE_WALLET_WWDR_CERT_BASE64")
                ? "a" : "";
        String google = configured("GOOGLE_WALLET_ISSUER_ID", "GOOGLE_WALLET_SERVICE_ACCOUNT_BASE64") ? "g" : "";
        return apple + google;
    }

    public static Map<String, String> forPurchaser(Map<String, String> original, DocumentSnapshot event,
            String orderId, String orderLink) {
        try {
            String endpoint = Global.getEnv("WALLET_PASS_ENDPOINT_URL");
            String enabled = (Boolean.parseBoolean(Global.getEnv("APPLE_WALLET_ENABLED")) ? "a" : "")
                    + (Boolean.parseBoolean(Global.getEnv("GOOGLE_WALLET_ENABLED")) ? "g" : "");
            if (enabled.isEmpty() || endpoint == null || !endpoint.startsWith("https://")
                    || !configured(SECRET) || Global.getEnv(SECRET).length() < 32) return original;
            Timestamp end = event.getTimestamp("endDate");
            long expiry = WalletOrder.expiry(end != null ? end : event.getTimestamp("startDate")).getEpochSecond();
            if (expiry <= Instant.now().getEpochSecond()) return original;
            String token = sign(orderId, expiry + "." + enabled);
            String url = endpoint + "?orderId=" + orderId + "&token=" + token;
            Map<String, String> variables = new HashMap<>(original);
            variables.put("orderLink", orderLink + "#wallet=" + token);
            if (enabled.contains("a")) variables.put("appleWalletUrl", url + "&platform=apple");
            if (enabled.contains("g")) variables.put("googleWalletUrl", url + "&platform=google");
            return variables;
        } catch (RuntimeException e) {
            LoggerFactory.getLogger(WalletLinks.class).warn("Skipped wallet links for order {}", orderId);
            return original;
        }
    }

    private static String sign(String orderId, String payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(Global.getEnv(SECRET).getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] signature = mac.doFinal((orderId + "." + payload).getBytes(StandardCharsets.UTF_8));
            return payload + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(signature);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    static boolean valid(String orderId, String platform, String token) {
        if (!orderId.matches("[A-Za-z0-9_-]{10,128}") || !configured(SECRET)
                || Global.getEnv(SECRET).length() < 32
                || !token.matches("[0-9]{10,11}\\.(a|g|ag)\\.[A-Za-z0-9_-]{43}")) return false;
        String[] parts = token.split("\\.");
        String provider = switch (platform) {
            case "apple" -> "a";
            case "google" -> "g";
            default -> "-";
        };
        return Long.parseLong(parts[0]) > Instant.now().getEpochSecond()
                && parts[1].contains(provider) && providers().contains(provider)
                && MessageDigest.isEqual(sign(orderId, parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII),
                        token.getBytes(StandardCharsets.US_ASCII));
    }
}
