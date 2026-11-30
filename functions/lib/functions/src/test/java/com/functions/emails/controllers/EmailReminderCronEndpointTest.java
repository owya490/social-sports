package com.functions.emails.controllers;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.BufferedWriter;
import java.io.StringWriter;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

import com.functions.stripe.config.StripeConfig;
import com.google.cloud.functions.HttpRequest;
import com.google.cloud.functions.HttpResponse;

public class EmailReminderCronEndpointTest {
    private MockedStatic<StripeConfig> stripeConfigMock;

    @Before
    public void setUp() {
        stripeConfigMock = mockStatic(StripeConfig.class);
    }

    @After
    public void tearDown() {
        if (stripeConfigMock != null) {
            stripeConfigMock.close();
        }
    }

    @Test
    public void handlesOptionsPreflightRequest() throws Exception {
        AtomicInteger runs = new AtomicInteger();
        EmailReminderCronEndpoint endpoint = new EmailReminderCronEndpoint(runs::incrementAndGet);
        HttpRequest request = mock(HttpRequest.class);
        HttpResponse response = mock(HttpResponse.class);
        when(request.getMethod()).thenReturn("OPTIONS");

        endpoint.service(request, response);

        verify(response).setStatusCode(204);
        assertEquals(0, runs.get());
    }

    @Test
    public void rejectsNonGetRequestsWithMethodNotAllowed() throws Exception {
        AtomicInteger runs = new AtomicInteger();
        EmailReminderCronEndpoint endpoint = new EmailReminderCronEndpoint(runs::incrementAndGet);
        HttpRequest request = mock(HttpRequest.class);
        HttpResponse response = mock(HttpResponse.class);
        StringWriter body = new StringWriter();
        when(request.getMethod()).thenReturn("POST");
        when(response.getWriter()).thenReturn(new BufferedWriter(body));

        endpoint.service(request, response);

        verify(response).setStatusCode(405);
        verify(response).appendHeader("Allow", "GET");
        assertEquals(0, runs.get());
    }

    @Test
    public void runsRemindersOnGetAndReturnsExpectedMessage() throws Exception {
        AtomicInteger runs = new AtomicInteger();
        EmailReminderCronEndpoint endpoint = new EmailReminderCronEndpoint(runs::incrementAndGet);
        HttpRequest request = mock(HttpRequest.class);
        HttpResponse response = mock(HttpResponse.class);
        StringWriter body = new StringWriter();
        BufferedWriter writer = new BufferedWriter(body);
        when(request.getMethod()).thenReturn("GET");
        when(response.getWriter()).thenReturn(writer);

        endpoint.service(request, response);
        writer.flush();

        verify(response).setStatusCode(200);
        assertEquals(1, runs.get());
        assertEquals("Sent all reminders for upcoming events.", body.toString());
    }

    @Test
    public void returns500WhenReminderPassThrows() throws Exception {
        EmailReminderCronEndpoint endpoint = new EmailReminderCronEndpoint(() -> {
            throw new IllegalStateException("Firestore unavailable");
        });
        HttpRequest request = mock(HttpRequest.class);
        HttpResponse response = mock(HttpResponse.class);
        StringWriter body = new StringWriter();
        BufferedWriter writer = new BufferedWriter(body);
        when(request.getMethod()).thenReturn("GET");
        when(response.getWriter()).thenReturn(writer);

        endpoint.service(request, response);
        writer.flush();

        verify(response).setStatusCode(500);
        assertEquals("Email reminder pass failed: Firestore unavailable", body.toString());
    }
}
