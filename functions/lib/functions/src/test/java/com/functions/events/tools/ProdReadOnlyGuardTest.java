package com.functions.events.tools;

import static org.junit.Assert.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.io.IOException;
import java.util.List;
import java.util.Locale;

import org.junit.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.functions.events.tools.ProdReadOnlyGuard.TokenInfoClient;

public class ProdReadOnlyGuardTest {
    private static final String TOKEN = "test-token";
    private static final String READONLY = "recurring-readonly@socialsportsprod.iam.gserviceaccount.com";

    @Test
    public void acceptsLiveReadonlyServiceAccountToken() {
        var guard = new ProdReadOnlyGuard(token -> tokenInfo(READONLY, "3600"));
        guard.check(TOKEN, READONLY);
        guard.check(TOKEN, READONLY.toUpperCase(Locale.ROOT));
    }

    @Test
    public void refusesOtherServiceAccountsAndUserAccounts() {
        assertRefused(() -> new ProdReadOnlyGuard(token ->
                tokenInfo("not-readonly@socialsportsprod.iam.gserviceaccount.com", "1")).check(TOKEN, READONLY));
        for (String email : List.of("writer@socialsportsprod.iam.gserviceaccount.com",
                "writer@readonly-project.iam.gserviceaccount.com", "recurring-readonly@example.iam.gserviceaccount.com",
                "readonly@gmail.com")) {
            assertRefused(() -> new ProdReadOnlyGuard(token -> tokenInfo(email, "1")).check(TOKEN, email));
        }
    }

    @Test
    public void refusesMissingOrExpiredToken() {
        TokenInfoClient client = mock(TokenInfoClient.class);
        assertRefused(() -> new ProdReadOnlyGuard(client).check("", READONLY));
        verifyNoInteractions(client);
        assertRefused(() -> new ProdReadOnlyGuard(token -> tokenInfo(READONLY, "0")).check(TOKEN, READONLY));
    }

    @Test
    public void refusesTokenInfoErrorsWithoutExposingToken() {
        IllegalStateException error = assertRefused(() -> new ProdReadOnlyGuard(token -> {
            throw new IOException("Service rejected " + token);
        }).check(TOKEN, READONLY));
        assertFalse(error.toString().contains(TOKEN));
        assertRefused(() -> new ProdReadOnlyGuard(token -> new ObjectMapper().createObjectNode()
                .put("error", "invalid_token").put("email", READONLY).put("expires_in", 1)).check(TOKEN, READONLY));
    }

    private static JsonNode tokenInfo(String email, String expiry) {
        return new ObjectMapper().createObjectNode().put("email", email).put("expires_in", expiry);
    }

    private static IllegalStateException assertRefused(Runnable check) {
        try {
            check.run();
        } catch (IllegalStateException expected) {
            return expected;
        }
        throw new AssertionError("Expected the guard to refuse the token");
    }
}
