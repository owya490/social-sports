package com.functions.emails.controllers;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.functions.emails.EmailService;
import com.functions.global.controllers.AbstractConfiguredHttpFunction;
import com.google.cloud.functions.HttpRequest;
import com.google.cloud.functions.HttpResponse;

/**
 * Cron endpoint that sends reminder emails for active events starting tomorrow in Australia/Sydney.
 * Cloud Scheduler invokes this endpoint daily at 12:00 Australia/Sydney.
 */
public class EmailReminderCronEndpoint extends AbstractConfiguredHttpFunction {
    private static final Logger logger = LoggerFactory.getLogger(EmailReminderCronEndpoint.class);

    @FunctionalInterface
    interface ReminderRunner {
        void run() throws Exception;
    }

    private final ReminderRunner reminderRunner;

    public EmailReminderCronEndpoint() {
        this(EmailService::sendUpcomingEventReminders);
    }

    EmailReminderCronEndpoint(ReminderRunner reminderRunner) {
        this.reminderRunner = reminderRunner;
    }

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

        if (!"GET".equalsIgnoreCase(request.getMethod())) {
            response.setStatusCode(405);
            response.appendHeader("Allow", "GET");
            response.getWriter().write(
                    "The EmailReminderCronEndpoint only supports GET requests.");
            return;
        }

        try {
            reminderRunner.run();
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
