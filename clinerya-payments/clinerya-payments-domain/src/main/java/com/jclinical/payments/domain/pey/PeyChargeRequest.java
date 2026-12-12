package com.jclinical.payments.domain.pey;

import java.util.Objects;
import java.util.UUID;

/** Solicitud inmutable; el monto está expresado en centavos enteros. */
public record PeyChargeRequest(UUID intentId, long amountCents, PeyChargeMode mode) {
    public PeyChargeRequest {
        Objects.requireNonNull(intentId, "intentId es obligatorio");
        Objects.requireNonNull(mode, "mode es obligatorio");
        if (amountCents <= 0) throw new IllegalArgumentException("amountCents debe ser positivo");
    }

    /** Llave natural estable para deduplicar la emisión: el UUID del intent. */
    public String idempotencyKey() { return intentId.toString(); }
}
