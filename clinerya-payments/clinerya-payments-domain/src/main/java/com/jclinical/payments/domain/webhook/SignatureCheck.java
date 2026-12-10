package com.jclinical.payments.domain.webhook;

/** Resultado de verificar la firma Standard Webhooks de una notificación. */
public enum SignatureCheck {
    VALID,
    MISSING_HEADERS,
    STALE_TIMESTAMP,
    BAD_SIGNATURE
}
