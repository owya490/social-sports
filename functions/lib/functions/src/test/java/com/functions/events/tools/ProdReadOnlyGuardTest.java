package com.functions.events.tools;

import static org.junit.Assert.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.io.IOException;

import org.junit.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.functions.events.tools.ProdReadOnlyGuard.TokenInfoClient;

public class ProdReadOnlyGuardTest {
    private static final String TOKEN = "test-token";
    private static final String READONLY = "recurring-readonly@socialsportsprod.iam.gserviceaccount.com";

    @Test
    public void acceptsLiveReadonlyServiceAccountToken() {
        new ProdReadOnlyGuard(token -> tokenInfo(READONLY, "3600")).check(TOKEN);
    }

    @Test
    public void refusesOtherServiceAccountsAndUserAccounts() {
        assertRefused(() -> new ProdReadOnlyGuard(
                token -> tokenInfo("writer@socialsportsprod.iam.gserviceaccount.com", "1")).check(TOKEN));
        assertRefused(() -> new ProdReadOnlyGuard(
                token -> tokenInfo("writer@readonly-project.iam.gserviceaccount.com", "1")).check(TOKEN));
        assertRefused(() -> new ProdReadOnlyGuard(
                token -> tokenInfo("recurring-readonly@example.iam.gserviceaccount.com", "1")).check(TOKEN));
        assertRefused(() -> new ProdReadOnlyGuard(token -> tokenInfo("readonly@gmail.com", "1")).check(TOKEN));
    }

    @Test
    public void refusesMissingOrExpiredToken() {
        TokenInfoClient client = mock(TokenInfoClient.class);
        assertRefused(() -> new ProdReadOnlyGuard(client).check(""));
        verifyNoInteractions(client);
        assertRefused(() -> new ProdReadOnlyGuard(token -> tokenInfo(READONLY, "0")).check(TOKEN));
    }

    @Test
    public void refusesTokenInfoErrorsWithoutExposingToken() {
        IllegalStateException error = assertRefused(() -> new ProdReadOnlyGuard(token -> {
            throw new IOException("Service rejected " + token);
        }).check(TOKEN));
        assertFalse(error.toString().contains(TOKEN));
        assertRefused(() -> new ProdReadOnlyGuard(token -> new ObjectMapper().createObjectNode()
                .put("error", "invalid_token").put("email", READONLY).put("expires_in", 1)).check(TOKEN));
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
