package com.functions.emails.controllers;

import java.time.LocalDate;
import java.time.ZoneId;

import com.functions.emails.EmailReminderService;
import com.functions.global.controllers.AbstractConfiguredHttpFunction;
import com.google.cloud.functions.HttpRequest;
import com.google.cloud.functions.HttpResponse;

/**
 * Cloud Scheduler calls this every day at 12:00 Sydney time. Each request sends every reminder again,
 * so the function must not allow unauthenticated requests.
 */
public class EmailReminderCronEndpoint extends AbstractConfiguredHttpFunction {
    @Override
    public void service(HttpRequest request, HttpResponse response) throws Exception {
        EmailReminderService.sendEmailReminders(LocalDate.now(ZoneId.of("Australia/Sydney")).plusDays(1));
        response.getWriter().write("Sent all reminders for upcoming events.");
    }
}
