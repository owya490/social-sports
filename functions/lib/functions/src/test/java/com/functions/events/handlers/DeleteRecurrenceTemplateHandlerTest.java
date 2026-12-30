package com.functions.events.handlers;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import com.functions.events.models.requests.DeleteRecurrenceTemplateRequest;
import com.functions.events.models.responses.DeleteRecurrenceTemplateResponse;
import com.functions.global.models.AuthContext;

public class DeleteRecurrenceTemplateHandlerTest {
    @Test
    public void passesAuthenticatedOrganiserToDelete() throws Exception {
        DeleteRecurrenceTemplateHandler handler = new DeleteRecurrenceTemplateHandler() {
            @Override
            protected void delete(String templateId, String organiserId) {
                assertEquals("template-1", templateId);
                assertEquals("organiser-1", organiserId);
            }
        };
        DeleteRecurrenceTemplateResponse response = handler.handle(new DeleteRecurrenceTemplateRequest("template-1"),
                AuthContext.authenticated("organiser-1"));
        assertEquals("template-1", response.recurrenceTemplateId());
    }

    @Test(expected = IllegalArgumentException.class)
    public void requiresTemplateId() throws Exception {
        new DeleteRecurrenceTemplateHandler().handle(new DeleteRecurrenceTemplateRequest("  "),
                AuthContext.authenticated("organiser-1"));
    }
}
