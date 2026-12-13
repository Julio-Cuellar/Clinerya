package com.jclinical.core.events;

import java.time.Instant;
import java.util.UUID;

/**
 * {@code payment.retry.rejected}: Payments rechazo el comando de reintento (indice de intent vivo o comando
 * vencido). {@code intentId} es el id <b>propuesto</b> por Automation, que nunca llega a crearse. Productor: B6b.
 * Consumidor: Automation (A4): CAS correlacionado {@code AWAITING_PAYMENT AND active_intent_id = intentId AND
 * active_attempt = attemptNumber -> PAYMENT_FAILED}. Sin PII (I9).
 */
public record PaymentRetryRejectedEvent(
        UUID eventId,
        UUID clinicId,
        UUID requestId,
        UUID intentId,
        int attemptNumber,
        String reason,
        Instant occurredAt
) {}
