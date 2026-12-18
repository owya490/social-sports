package com.functions.wallet;

import com.functions.global.handlers.Global;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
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

    public static Map<String, String> forPurchaser(Map<String, String> original, String orderId, String orderLink) {
        try {
            if (!configured("PROJECT_NAME", SECRET) || Global.getEnv(SECRET).length() < 32) return original;
            String endpoint = "https://australia-southeast1-" + Global.getEnv("PROJECT_NAME")
                    + ".cloudfunctions.net/walletPassEndpoint";
            String token = sign(orderId);
            String url = endpoint + "?orderId=" + orderId + "&token=" + token;
            Map<String, String> variables = new HashMap<>(original);
            variables.put("orderLink", orderLink + "#wallet=" + token);
            variables.put("appleWalletUrl", url + "&platform=apple");
            variables.put("googleWalletUrl", url + "&platform=google");
            return variables;
        } catch (RuntimeException e) {
            LoggerFactory.getLogger(WalletLinks.class).warn("Skipped wallet links for order {}", orderId);
            return original;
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

    static boolean valid(String orderId, String platform, String token) {
        if (!orderId.matches("[A-Za-z0-9_-]{10,128}") || !configured("PROJECT_NAME", SECRET)
                || Global.getEnv(SECRET).length() < 32 || !token.matches("[A-Za-z0-9_-]{43}")
                || !("apple".equals(platform) || "google".equals(platform))) return false;
        return MessageDigest.isEqual(sign(orderId).getBytes(StandardCharsets.US_ASCII),
                token.getBytes(StandardCharsets.US_ASCII));
    }
}
