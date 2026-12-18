package com.functions.emails;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mockStatic;

import com.functions.global.handlers.Global;
import java.util.Set;
import java.util.UUID;
import org.junit.Test;

public class EmailServiceTest {
    @Test
    public void walletVariablesUseLoopsLinkNamesOnlyWhenConfigured() {
        String orderId = "order12345678";
        String orderLink = "https://example.org/order/" + orderId;
        try (var env = mockStatic(Global.class)) {
            env.when(() -> Global.getEnv("PROJECT_NAME")).thenReturn("socialsports-44162");
            assertTrue(EmailService.buildWalletVariables(orderId, orderLink).isEmpty());

            env.when(() -> Global.getEnv("WALLET_LINK_SIGNING_SECRET")).thenReturn(UUID.randomUUID().toString());
            var variables = EmailService.buildWalletVariables(orderId, orderLink);
            assertEquals(Set.of("orderLink", "appleWalletLink", "googleWalletLink"), variables.keySet());
            assertTrue(variables.get("orderLink").startsWith(orderLink + "#wallet="));
            assertTrue(variables.get("appleWalletLink").endsWith("&platform=apple"));
            assertTrue(variables.get("googleWalletLink").endsWith("&platform=google"));
        }
    }
}
