package com.functions.emails.controllers;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.functions.emails.EmailReminderService;
import com.functions.global.controllers.AbstractConfiguredHttpFunction;
import com.google.cloud.functions.HttpRequest;
import com.google.cloud.functions.HttpResponse;

/**
 * Cron endpoint that emails the purchasers of events that start tomorrow.
 *
 * <p>Designed to be triggered by Cloud Scheduler every day at 12:00 Sydney time. Each request sends
 * every reminder again, so the function must not allow unauthenticated requests.
 */
public class EmailReminderCronEndpoint extends AbstractConfiguredHttpFunction {
    private static final Logger logger = LoggerFactory.getLogger(EmailReminderCronEndpoint.class);

    @Override
    public void service(HttpRequest request, HttpResponse response) throws Exception {
        response.appendHeader("Access-Control-Allow-Origin", "*");
        response.appendHeader("Access-Control-Allow-Methods", "GET, OPTIONS");
        response.appendHeader("Access-Control-Allow-Headers", "Content-Type, Authorization");
        response.appendHeader("Access-Control-Max-Age", "3600");

        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            logger.info("Handling OPTIONS request: {}", request);
            response.setStatusCode(204);
            return;
        }

        if (!request.getMethod().equalsIgnoreCase("GET")) {
            response.setStatusCode(405);
            response.appendHeader("Allow", "GET");
            response.getWriter().write(
                    "The EmailReminderCronEndpoint only supports GET requests.");
            return;
        }

        try {
            EmailReminderService.sendEmailReminders();
        } catch (Exception e) {
            logger.error("Error during email reminder pass", e);
            response.setStatusCode(500);
            response.getWriter().write("Email reminder pass failed: " + e.getMessage());
            return;
        }

        response.setStatusCode(200);
        response.getWriter().write("Sent all reminders for upcoming events.");
    }
}
