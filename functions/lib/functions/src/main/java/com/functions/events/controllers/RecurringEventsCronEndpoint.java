package com.functions.events.controllers;

import com.functions.events.repositories.RecurringEventsCronRunRepository;
import com.functions.events.services.RecurrenceScheduleCronService;
import com.functions.events.services.RecurrenceScheduleCronService.RunResult;
import com.functions.global.controllers.AbstractConfiguredHttpFunction;
import com.functions.utils.JavaUtils;
import com.google.cloud.functions.HttpRequest;
import com.google.cloud.functions.HttpResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.LocalDate;

public class RecurringEventsCronEndpoint extends AbstractConfiguredHttpFunction {
    private static final Logger logger = LoggerFactory.getLogger(RecurringEventsCronEndpoint.class);

    private record Summary(int created, int held, int failed, int movedToInactive) {
    }

    private final Clock clock;

    public RecurringEventsCronEndpoint() {
        this(Clock.systemUTC());
    }

    public RecurringEventsCronEndpoint(Clock clock) {
        this.clock = clock;
    }

    @Override
    public void service(HttpRequest request, HttpResponse response) throws Exception {
        // Set CORS headers for all responses
        response.appendHeader("Access-Control-Allow-Origin", "*");
        response.appendHeader("Access-Control-Allow-Methods", "GET, OPTIONS");
        response.appendHeader("Access-Control-Allow-Headers", "Content-Type, Authorization");
        response.appendHeader("Access-Control-Max-Age", "3600"); // Cache preflight for 1 hour

        // Handle preflight (OPTIONS) requests
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            logger.info("Handling OPTIONS request: {}", request);
            response.setStatusCode(204); // No Content
            return;
        }

        if (!(request.getMethod().equalsIgnoreCase("GET"))) {
            response.setStatusCode(405); // Method Not Allowed
            response.appendHeader("Allow", "GET"); // Inform client that only GET is allowed
            response.getWriter().write("The RecurringEventsConEndpoint only supports GET requests.");
            return;
        }

        // Read before the run, so that a run that passes midnight does not count for the next day.
        LocalDate runDate = LocalDate.ofInstant(clock.instant(), RecurrenceScheduleCronService.CRON_ZONE);
        RunResult result = new RecurrenceScheduleCronService(clock,
                RecurrenceScheduleCronService.configuredCutoverDate()).runAll();
        try {
            RecurringEventsCronRunRepository.recordCompleted(runDate);
        } catch (Exception e) {
            logger.error("recurringEventsCron finished, but could not record the run of {}", runDate, e);
        }
        response.setStatusCode(result.failedSeriesIds().isEmpty() ? 200 : 500);
        response.setContentType("application/json");
        // This endpoint needs no sign-in, so the response must not name series or events.
        response.getWriter().write(JavaUtils.objectMapper.writeValueAsString(new Summary(result.createdEventIds().size(),
                result.heldSeriesIds().size(), result.failedSeriesIds().size(),
                result.movedToInactiveSeriesIds().size())));
    }
}
