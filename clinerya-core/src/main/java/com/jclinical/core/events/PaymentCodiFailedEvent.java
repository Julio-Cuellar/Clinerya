package com.jclinical.core.events;

import java.time.Instant;
import java.util.UUID;

/**
 * {@code payment.codi.failed}: el intento termino sin cargo probado ({@code ISSUE_FAILED}) o con cargo probado no
 * cobrable ({@code CLOSED}); unico estado terminal con reintento seguro (N-21). Excepcion: sin intent, el rechazo
 * de un {@code request.resolved} vencido se emite con {@link #REQUEST_EXPIRED}, {@code attemptNumber = 1} y un
 * {@code intentId} determinista (UUIDv5 del eventId) que nunca existe en Payments (N-27). Productor: B6/B12.
 * Consumidor: Automation (A4): {@code AWAITING_PAYMENT -> PAYMENT_FAILED}, libera el hold y avisa al paciente.
 * Sin PII (I9); deduplicado por {@code eventId} (I6).
 */
public record PaymentCodiFailedEvent(
        UUID eventId,
        UUID clinicId,
        UUID requestId,
        UUID intentId,
        int attemptNumber,
        String reason,
        Instant occurredAt
) {
    /** Motivo del rechazo de un {@code request.resolved} entregado despues de {@code validUntil}. */
    public static final String REQUEST_EXPIRED = "REQUEST_EXPIRED";
}
