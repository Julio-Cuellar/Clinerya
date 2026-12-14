package com.jclinical.payments.domain.jobs;

import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.pey.PeyChargeMode;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Lo que B12 lee de un {@code payment_intents}: ids de correlacion, canal, cobro de Pey y tiempos (UTC). No lleva el
 * paciente ni su seudonimo. {@code updatedAt} es la entrada al estado actual: cada CAS la actualiza.
 * {@link #toString()} omite el {@code chargeId} (no debe llegar a logs ni etiquetas).
 */
public record JobIntent(UUID id, UUID clinicId, UUID requestId, int attemptNumber, PaymentIntentStatus status,
                        PeyChargeMode channel, String chargeId, Instant expiresAt, Instant updatedAt) {

    public JobIntent {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(clinicId, "clinicId");
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(updatedAt, "updatedAt");
    }

    /** @return copia con otro estado y la nueva marca {@code updated_at} (para dobles y pruebas) */
    public JobIntent withStatus(PaymentIntentStatus next, Instant at) {
        return new JobIntent(id, clinicId, requestId, attemptNumber, next, channel, chargeId, expiresAt, at);
    }

    @Override
    public String toString() {
        return "JobIntent[id=" + id + ", status=" + status + ", attempt=" + attemptNumber + "]";
    }
}
