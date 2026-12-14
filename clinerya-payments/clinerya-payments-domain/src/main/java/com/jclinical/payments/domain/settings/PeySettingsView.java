package com.jclinical.payments.domain.settings;

import java.time.Instant;
import java.util.UUID;

/**
 * Configuración pública para el administrador, con una ruta relativa de webhook y verificaciones en UTC.
 * La API key solo se representa mediante su pista y el secreto del webhook solo mediante su presencia.
 */
public record PeySettingsView(boolean hasApiKey, String apiKeyHint, boolean hasWebhookSecret,
                              String webhookPath, String peyAccountRef, UUID cashBankAccountId, boolean active,
                              boolean canActivate, Instant connectionVerifiedAt, Instant webhookVerifiedAt) {

    @Override
    public String toString() {
        return "PeySettingsView[hasApiKey=" + hasApiKey + ", hasWebhookSecret=" + hasWebhookSecret
                + ", active=" + active + ", canActivate=" + canActivate + "]";
    }
}
