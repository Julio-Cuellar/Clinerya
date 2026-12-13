package com.jclinical.payments.domain.webhook;

public enum WebhookOutcome {
    ACCEPTED,
    ACCEPTED_REPLAY,
    ACCEPTED_DUPLICATE,
    ACCEPTED_UNPARSEABLE,
    REJECTED_MISSING_HEADERS,
    REJECTED_STALE,
    REJECTED_SIGNATURE,
    REJECTED_INVALID_PAYLOAD,
    UNKNOWN_KEY,
    NOT_CONFIGURED;

    /** Pey deja de reintentar ante cualquier 2xx. */
    public boolean accepted() {
        return name().startsWith("ACCEPTED");
    }
}
