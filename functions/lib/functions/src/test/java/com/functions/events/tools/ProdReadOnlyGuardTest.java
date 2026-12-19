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
    private static final String PROD = "socialsportsprod";
    private static final String TOKEN = "test-token";
    private static final String READONLY = "recurring-readonly@example.iam.gserviceaccount.com";

    @Test
    public void acceptsLiveReadonlyServiceAccountToken() {
        ProdReadOnlyGuard.check(PROD, TOKEN, token -> tokenInfo(READONLY, "3600"));
    }

    @Test
    public void refusesOtherServiceAccountsAndUserAccounts() {
        assertRefused(() -> ProdReadOnlyGuard.check(PROD, TOKEN,
                token -> tokenInfo("writer@example.iam.gserviceaccount.com", "1")));
        assertRefused(() -> ProdReadOnlyGuard.check(PROD, TOKEN, token -> tokenInfo("readonly@gmail.com", "1")));
    }

    @Test
    public void refusesMissingOrExpiredToken() {
        TokenInfoClient client = mock(TokenInfoClient.class);
        assertRefused(() -> ProdReadOnlyGuard.check(PROD, "", client));
        verifyNoInteractions(client);
        assertRefused(() -> ProdReadOnlyGuard.check(PROD, TOKEN, token -> tokenInfo(READONLY, "0")));
    }

    @Test
    public void refusesTokenInfoErrorsWithoutExposingToken() {
        IllegalStateException error = assertRefused(() -> ProdReadOnlyGuard.check(PROD, TOKEN, token -> {
            throw new IOException("Service rejected " + token);
        }));
        assertFalse(error.toString().contains(TOKEN));
        assertRefused(() -> ProdReadOnlyGuard.check(PROD, TOKEN, token -> new ObjectMapper().createObjectNode()
                .put("error", "invalid_token").put("email", READONLY).put("expires_in", 1)));
    }

    @Test
    public void skipsTokenInfoForDev() {
        TokenInfoClient client = mock(TokenInfoClient.class);
        ProdReadOnlyGuard.check("socialsports-44162", TOKEN, client);
        verifyNoInteractions(client);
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
