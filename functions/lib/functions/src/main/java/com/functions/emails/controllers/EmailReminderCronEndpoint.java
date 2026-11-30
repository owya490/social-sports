package com.functions.emails.controllers;

import com.functions.emails.EmailService;
import com.google.cloud.functions.HttpFunction;
import com.google.cloud.functions.HttpRequest;
import com.google.cloud.functions.HttpResponse;

/**
 * Daily cron that sends event reminder emails for events starting tomorrow in Sydney.
 * Cloud Scheduler calls this at 12:00 Australia/Sydney.
 * The function is not public. Only the scheduler service account can invoke it.
 */
public class EmailReminderCronEndpoint implements HttpFunction {

    @Override
    public void service(HttpRequest request, HttpResponse response) throws Exception {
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
