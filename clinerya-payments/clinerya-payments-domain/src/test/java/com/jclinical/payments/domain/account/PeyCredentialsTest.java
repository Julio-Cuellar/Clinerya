package com.jclinical.payments.domain.account;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.jclinical.payments.domain.secret.PeyApiKey;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PeyCredentialsTest {

    private static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final String WEBHOOK_KEY = "k".repeat(43);

    @Test
    void aFreshClinicHasNeitherSecret() {
        PeyCredentials credentials = PeyCredentials.empty(CLINIC, WEBHOOK_KEY);

        assertFalse(credentials.hasApiKey());
        assertFalse(credentials.hasWebhookSecret());
        assertEquals(WEBHOOK_KEY, credentials.webhookKey());
    }

    @Test
    void reportsWhichSecretsAreConfigured() {
        PeyCredentials credentials = new PeyCredentials(CLINIC, PeyApiKey.of("pey_live_abcd1234"), "whsec_c2VjcmV0",
                WEBHOOK_KEY, null, null);

        assertTrue(credentials.hasApiKey());
        assertTrue(credentials.hasWebhookSecret());
    }

    @Test
    void neverPrintsTheApiKeyNorTheWebhookSecret() {
        PeyCredentials credentials = new PeyCredentials(CLINIC, PeyApiKey.of("pey_live_abcd1234"), "whsec_c2VjcmV0",
                WEBHOOK_KEY, Instant.parse("2030-01-01T00:00:00Z"), null);

        String text = credentials.toString();

        assertFalse(text.contains("pey_live_abcd1234"));
        assertFalse(text.contains("c2VjcmV0"));
        assertFalse(text.contains(WEBHOOK_KEY));
    }

    @Test
    void theClinicAndTheWebhookKeyAreRequired() {
        assertThrows(NullPointerException.class, () -> PeyCredentials.empty(null, WEBHOOK_KEY));
        assertThrows(NullPointerException.class, () -> PeyCredentials.empty(CLINIC, null));
        assertThrows(IllegalArgumentException.class, () -> PeyCredentials.empty(CLINIC, " "));
    }

    @Test
    void aBlankWebhookSecretIsRejectedInsteadOfStoredAsConfigured() {
        assertThrows(IllegalArgumentException.class,
                () -> new PeyCredentials(CLINIC, null, "  ", WEBHOOK_KEY, null, null));
    }
}
