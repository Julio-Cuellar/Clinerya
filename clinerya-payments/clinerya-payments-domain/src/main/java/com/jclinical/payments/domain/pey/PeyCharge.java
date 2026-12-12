package com.jclinical.payments.domain.pey;

import java.time.Instant;

/** Cobro aceptado por Pey. El monto se conserva en centavos y expiresAt es UTC. */
public record PeyCharge(String reference, String chargeId, long amountCents, Instant expiresAt, String qrPayload) {
    public PeyCharge {
        if (reference == null || reference.isBlank() || chargeId == null || chargeId.isBlank() || amountCents <= 0)
            throw new IllegalArgumentException("Datos del cobro incompletos");
    }
}
