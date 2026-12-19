package com.functions.events.tools;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

final class ProdReadOnlyGuard {
    private static final String REFUSAL = "Production requires a valid access token from the specified readonly service account.";
    private static final String PROD_SERVICE_ACCOUNT_SUFFIX = "@socialsportsprod.iam.gserviceaccount.com";
    private final TokenInfoClient client;

    interface TokenInfoClient {
        JsonNode lookup(String accessToken) throws IOException, InterruptedException;
    }

    ProdReadOnlyGuard() {
        this(ProdReadOnlyGuard::tokenInfo);
    }

    ProdReadOnlyGuard(TokenInfoClient client) {
        this.client = client;
    }

    void check(String accessToken, String expectedServiceAccount) {
        if (accessToken == null || accessToken.isBlank()) {
            throw new IllegalStateException("Set RECURRING_DRY_RUN_ACCESS_TOKEN for production.");
        }
        if (expectedServiceAccount == null || expectedServiceAccount.isBlank()) {
            throw new IllegalStateException("Set RECURRING_DRY_RUN_EXPECTED_SA for production.");
        }

        JsonNode info;
        try {
            info = client.lookup(accessToken);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(REFUSAL);
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException(REFUSAL);
        }

        if (info == null || info.has("error")) {
            throw new IllegalStateException(REFUSAL);
        }
        String email = info.path("email").asText().toLowerCase(Locale.ROOT);
        JsonNode expires = info.path("expires_in");
        int separator = email.indexOf('@');
        if (!email.equals(expectedServiceAccount.toLowerCase(Locale.ROOT))
                || separator < 0 || !email.substring(separator).equals(PROD_SERVICE_ACCOUNT_SUFFIX)
                || !email.substring(0, separator).contains("readonly")
                || !(expires.isTextual() || expires.isIntegralNumber()) || expires.asLong(0) <= 0) {
            throw new IllegalStateException(REFUSAL);
        }
    }

    private static JsonNode tokenInfo(String accessToken) throws IOException, InterruptedException {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        HttpRequest request = HttpRequest.newBuilder(URI.create("https://oauth2.googleapis.com/tokeninfo"))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(
                        "access_token=" + URLEncoder.encode(accessToken, StandardCharsets.UTF_8)))
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException("Token info request failed.");
        }
        return new ObjectMapper().readTree(response.body());
    }
}
