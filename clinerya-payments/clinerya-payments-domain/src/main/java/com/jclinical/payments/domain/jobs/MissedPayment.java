package com.jclinical.payments.domain.jobs;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Pago liquidado que {@code PeyClient.getCharge} encontro y que el webhook no trajo. Entra a la bandeja
 * ({@code pey_webhook_inbox}) como una fila {@code RECEIVED} para que B8/B14 lo registren por su camino de siempre.
 * Monto en centavos de MXN; instantes UTC. Sin datos personales.
 */
public record MissedPayment(UUID intentId, String chargeId, String transactionId, long amountCents, Instant paidAt,
                            String eventType, Instant receivedAt) {

    public MissedPayment {
        Objects.requireNonNull(intentId, "intentId");
        Objects.requireNonNull(chargeId, "chargeId");
        Objects.requireNonNull(transactionId, "transactionId");
        Objects.requireNonNull(paidAt, "paidAt");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(receivedAt, "receivedAt");
    }

    /** Sin el {@code chargeId} completo: no debe llegar a un log. */
    @Override
    public String toString() {
        return "MissedPayment[intentId=" + intentId + ", amountCents=" + amountCents + "]";
    }
}
