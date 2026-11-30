package com.functions.emails.controllers;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.functions.emails.EmailService;
import com.google.cloud.functions.HttpFunction;
import com.google.cloud.functions.HttpRequest;
import com.google.cloud.functions.HttpResponse;

/**
 * Daily cron that sends event reminder emails for events starting tomorrow in Sydney.
 * Cloud Scheduler calls this at 12:00 Australia/Sydney.
 */
public class EmailReminderCronEndpoint implements HttpFunction {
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
            response.getWriter().write("The EmailReminderCronEndpoint only supports GET requests.");
            return;
        }

        EmailService.sendUpcomingEventReminderEmails();
        response.setStatusCode(200);
        response.getWriter().write("Sent all reminders for upcoming events.");
    }
}
