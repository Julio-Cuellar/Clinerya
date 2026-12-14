package com.jclinical.payments.infra.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PeyWebhookConfigTest {

    @Test
    void withoutASecretTheWebhookIsDisabledInsteadOfOpen() {
        assertTrue(PeyWebhookConfig.signature("", 300).isEmpty());
        assertTrue(PeyWebhookConfig.signature(null, 300).isEmpty());
    }

    @Test
    void aMalformedSecretStopsTheApplicationFromStarting() {
        assertThrows(IllegalArgumentException.class, () -> PeyWebhookConfig.signature("whsec_%%%", 300));
    }

    @Test
    void aValidSecretEnablesTheSignature() {
        assertTrue(PeyWebhookConfig.signature("whsec_MfKQ9r8GKYqrTwjUPD8ILPZIo2LaLaSw", 300).isPresent());
    }
}
