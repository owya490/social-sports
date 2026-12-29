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
        if (!WalletLinks.valid(id, platform, token)) {
            unavailable(response, 403);
            return;
        }
        String operation = "loadOrder";
        try {
            WalletOrder data = WalletOrder.load(id).orElse(null);
            if (data == null) {
                unavailable(response, 404);
                return;
            }
            if ("apple".equals(platform)) {
                operation = "downloadApplePass";
                byte[] bytes = ApplePasses.configured().download(data);
                String extension = data.tickets().size() == 1 ? "pkpass" : "pkpasses";
                response.setContentType("application/vnd.apple." + extension);
                response.appendHeader("Content-Disposition", "attachment; filename=\"sportshub-" + id + "." + extension + "\"");
                response.getOutputStream().write(bytes);
            } else {
                operation = "configureGoogleWallet";
                var google = GooglePasses.configured();
                operation = "createSaveUrl";
                String saveUrl = google.saveUrl(data);
                operation = "sendSaveUrl";
                if ("json".equals(request.getFirstQueryParameter("format").orElse(""))) {
                    response.setContentType("application/json");
                    response.getWriter().write(JSON.writeValueAsString(Map.of("saveUrl", saveUrl)));
                } else {
                    response.appendHeader("Location", saveUrl);
                    response.setStatusCode(302);
                }
            }
            logger.info("Issued {} wallet passes orderId={} count={}", platform, id, data.tickets().size());
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            String detail = e instanceof GooglePasses.Failure failure ? failure.getMessage()
                    : "operation=" + operation + " error=" + e.getClass().getSimpleName();
            logger.error("Wallet failed orderId={} platform={} {}", id, platform, detail);
            unavailable(response, 503);
        }
    }

    private static void unavailable(HttpResponse response, int status) throws java.io.IOException {
        response.setStatusCode(status);
        response.setContentType("text/plain; charset=utf-8");
        response.getWriter().write("Wallet passes are unavailable. Check your confirmation email or contact the organiser.");
    }
}
