package com.functions.wallet;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.cloud.functions.HttpFunction;
import com.google.cloud.functions.HttpRequest;
import com.google.cloud.functions.HttpResponse;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class WalletPassEndpoint implements HttpFunction {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Logger logger = LoggerFactory.getLogger(WalletPassEndpoint.class);

    @Override
    public void service(HttpRequest request, HttpResponse response) throws Exception {
        // Only the signed order token grants access. Browser requests do not use cookies.
        response.appendHeader("Access-Control-Allow-Origin", "*");
        response.appendHeader("Cache-Control", "private, no-store");
        response.appendHeader("Referrer-Policy", "no-referrer");
        if (!"GET".equals(request.getMethod())) {
            response.appendHeader("Allow", "GET");
            response.setStatusCode(405);
            return;
        }
        String id = request.getFirstQueryParameter("orderId").orElse("");
        String platform = request.getFirstQueryParameter("platform").orElse("");
        String token = request.getFirstQueryParameter("token").orElse("");
        WalletLinks.Validation validation = WalletLinks.validate(id, platform, token);
        if (validation != WalletLinks.Validation.VALID) {
            logger.warn("Wallet request rejected reason={}", validation);
            unavailable(response, 403);
            return;
        }
        long started = System.nanoTime();
        String stage = "order_lookup";
        logger.info("Wallet request validated orderId={} platform={}", id, platform);
        try {
            WalletOrder data = WalletOrder.load(id).orElse(null);
            if (data == null) {
                logger.warn("Wallet order unavailable orderId={} platform={} elapsedMs={}", id, platform, elapsedMillis(started));
                unavailable(response, 404);
                return;
            }
            logger.info("Wallet order loaded orderId={} platform={} ticketCount={} elapsedMs={}",
                    id, platform, data.tickets().size(), elapsedMillis(started));
            if ("apple".equals(platform)) {
                stage = "apple_generation";
                byte[] bytes = ApplePasses.configured().download(data);
                stage = "response_write";
                String extension = data.tickets().size() == 1 ? "pkpass" : "pkpasses";
                response.setContentType("application/vnd.apple." + extension);
                response.appendHeader("Content-Disposition", "attachment; filename=\"sportshub-" + id + "." + extension + "\"");
                response.getOutputStream().write(bytes);
            } else {
                stage = "google_generation";
                String saveUrl = GooglePasses.configured().saveUrl(data);
                stage = "response_write";
                if ("json".equals(request.getFirstQueryParameter("format").orElse(""))) {
                    response.setContentType("application/json");
                    response.getWriter().write(JSON.writeValueAsString(Map.of("saveUrl", saveUrl)));
                } else {
                    response.appendHeader("Location", saveUrl);
                    response.setStatusCode(302);
                }
            }
            logger.info("Issued {} wallet passes orderId={} count={} elapsedMs={}",
                    platform, id, data.tickets().size(), elapsedMillis(started));
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            logger.error("Wallet failed orderId={} platform={} stage={} error={} elapsedMs={}",
                    id, platform, stage, e.getClass().getSimpleName(), elapsedMillis(started));
            unavailable(response, 503);
        }
    }

    private static long elapsedMillis(long started) {
        return (System.nanoTime() - started) / 1_000_000;
    }

    private static void unavailable(HttpResponse response, int status) throws java.io.IOException {
        response.setStatusCode(status);
        response.setContentType("text/plain; charset=utf-8");
        response.getWriter().write("Wallet passes are unavailable. Check your confirmation email or contact the organiser.");
    }
}
