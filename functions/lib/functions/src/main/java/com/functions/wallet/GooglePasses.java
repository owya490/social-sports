package com.functions.wallet;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.functions.firebase.services.FirebaseService;
import com.functions.global.handlers.Global;
import com.functions.tickets.models.Ticket;
import com.functions.utils.UrlUtils;
import com.google.auth.oauth2.ServiceAccountCredentials;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

record GooglePasses(ServiceAccountCredentials account, String issuer, HttpClient client) {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private static final String API = "https://walletobjects.googleapis.com/walletobjects/v1/";

    static GooglePasses configured() throws IOException {
        String issuer = Global.getEnv("GOOGLE_WALLET_ISSUER_ID");
        if (issuer == null || !issuer.matches("[0-9]+")) {
            throw new IllegalStateException("Missing or invalid Google Wallet issuer ID");
        }
        var firebase = FirebaseService.getFirestore().getOptions().getCredentialsProvider();
        if (!(firebase.getCredentials() instanceof ServiceAccountCredentials credentials)) {
            throw new IllegalStateException("Firebase Admin credentials cannot sign Google Wallet passes");
        }
        return new GooglePasses(credentials, issuer, CLIENT);
    }

    String saveUrl(WalletOrder data) throws IOException, InterruptedException {
        String access;
        try {
            access = account.createScoped(List.of("https://www.googleapis.com/auth/wallet_object.issuer"))
                    .refreshAccessToken().getTokenValue();
        } catch (IOException e) {
            throw new Failure("refreshAccessToken", e);
        }
        var photo = PassPhoto.find(data.event().getOrganiserId());
        boolean blackLogo = photo.map(image -> "#000000".equals(image.foreground())).orElse(false);
        // Google keeps the original class on repeat saves. Each logo needs its own class.
        String classId = issuer + (blackLogo ? ".light_event_" : ".event_") + data.event().getEventId();
        create("eventTicketClass", eventClass(data, classId, blackLogo), access);
        var references = new ArrayList<Map<String, String>>();
        for (Ticket ticket : data.tickets()) {
            String id = issuer + ".ticket_" + ticket.getTicketId();
            var object = new LinkedHashMap<>(ticketObject(data, ticket, id, classId));
            photo.ifPresent(image -> {
                object.put("hexBackgroundColor", image.background());
                object.put("heroImage", Map.of("sourceUri", Map.of("uri", image.posterUrl())));
            });
            create("eventTicketObject", object, access);
            references.add(Map.of("id", id));
        }
        String header = encode(JSON.writeValueAsBytes(Map.of("alg", "RS256", "typ", "JWT")));
        String claims = encode(JSON.writeValueAsBytes(Map.of(
                "iss", account.getClientEmail(), "aud", "google", "typ", "savetowallet",
                "iat", Instant.now().getEpochSecond(), "origins", List.of(UrlUtils.SPORTSHUB_URL),
                "payload", Map.of("eventTicketObjects", references))));
        String body = header + "." + claims;
        return "https://pay.google.com/gp/v/save/" + body + "."
                + encode(account.sign(body.getBytes(StandardCharsets.US_ASCII)));
    }

    private void create(String resource, Map<String, Object> value, String access)
            throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(API + resource))
                .timeout(Duration.ofSeconds(10)).header("Authorization", "Bearer " + access)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(value))).build();
        HttpResponse<String> response;
        try {
            response = client.send(request, info -> failed(info.statusCode())
                    ? HttpResponse.BodySubscribers.ofString(StandardCharsets.UTF_8)
                    : HttpResponse.BodySubscribers.replacing(""));
        } catch (IOException e) {
            throw new Failure(resource, e);
        }
        int status = response.statusCode();
        if (failed(status)) {
            throw new Failure(resource, status, response.body());
        }
    }

    private static boolean failed(int status) {
        // Repeat saves reuse stable IDs. Never reactivate an existing ticket.
        return status != 409 && (status < 200 || status >= 300);
    }

    static final class Failure extends IOException {
        private Failure(String operation, IOException cause) {
            super("operation=" + operation + " error=" + cause.getClass().getSimpleName(), cause);
        }

        private Failure(String operation, int status, String body) {
            super("operation=" + operation + " googleHttpStatus=" + status + " reason=" + reason(body));
        }

        // Google can include ticket data in messages. Only log known error codes.
        private static String reason(String body) {
            if (body == null) return "unknown";
            try {
                var error = JSON.readTree(body).path("error");
                for (String path : List.of("/details/0/reason", "/errors/0/reason", "/status")) {
                    String code = error.at(path).asText();
                    switch (code) {
                        case "SERVICE_DISABLED", "ACCESS_TOKEN_SCOPE_INSUFFICIENT", "accessNotConfigured",
                                "forbidden", "authError", "invalid", "badRequest", "notFound", "rateLimitExceeded",
                                "INVALID_ARGUMENT", "PERMISSION_DENIED", "UNAUTHENTICATED", "RESOURCE_EXHAUSTED",
                                "NOT_FOUND", "FAILED_PRECONDITION", "INTERNAL", "UNAVAILABLE" -> { return code; }
                    }
                }
            } catch (IOException ignored) {
                // A proxy can return a non-JSON error page.
            }
            return "unknown";
        }
    }

    static Map<String, Object> eventClass(WalletOrder data, String id, boolean blackLogo) {
        var event = data.event();
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", id);
        value.put("issuerName", "SPORTSHUB");
        value.put("reviewStatus", "UNDER_REVIEW");
        value.put("eventName", local(java.util.Objects.toString(event.getName(), "SPORTSHUB ticket")));
        value.put("logo", Map.of("sourceUri", Map.of("uri", UrlUtils.SPORTSHUB_URL + "/images/logo.png")));
        String logo = blackLogo ? "sportshub-wide-black.png" : "sportshub-wide.png";
        value.put("wideLogo", Map.of("sourceUri", Map.of("uri",
                UrlUtils.SPORTSHUB_URL + "/images/wallet/" + logo)));
        value.put("hexBackgroundColor", blackLogo ? "#ffffff" : "#090909");
        if (event.getLocation() != null && !event.getLocation().isBlank()) {
            value.put("venue", Map.of("name", local(event.getLocation()), "address", local(event.getLocation())));
        }
        Map<String, String> dates = new LinkedHashMap<>();
        dates.put("start", data.start().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        if (data.end() != null) dates.put("end", data.end().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        value.put("dateTime", dates);
        return value;
    }

    static Map<String, Object> ticketObject(WalletOrder data, Ticket ticket, String id, String classId) {
        return Map.of("id", id, "classId", classId, "state", "ACTIVE",
                "ticketNumber", ticket.getTicketId(), "ticketType", local(WalletOrder.ticketType(ticket)),
                "barcode", Map.of("type", "QR_CODE", "value", ticket.getTicketId()),
                "validTimeInterval", Map.of("end", Map.of("date", data.expires().toString())),
                "textModulesData", List.of(Map.of("header", "Order ID", "body", data.order().getOrderId()),
                        Map.of("header", "Purchaser", "body", java.util.Objects.toString(data.order().getFullName(), "Guest"))));
    }

    private static Map<String, Object> local(String value) {
        return Map.of("defaultValue", Map.of("language", "en-AU", "value", value));
    }

    private static String encode(byte[] data) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(data);
    }
}
