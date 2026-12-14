package com.jclinical.core.events;

import java.time.Instant;
import java.util.UUID;

/**
 * {@code payment.retry.requested}: comando de Automation (accion de reintento, desde {@code PAYMENT_FAILED}) para
 * que Payments cree el intento {@code attemptNumber} con el {@code intentId} propuesto. Payments nunca reintenta
 * por si mismo. El {@code eventId} es la llave de idempotencia del comando ({@code payments.consumed_commands}).
 * Sin PII (I9). Consumidor: Payments (B6b).
 *
 * @param intentId id propuesto por Automation: Payments lo usa como id del intent nuevo, o lo rechaza con
 *                 {@link PaymentRetryRejectedEvent} sin crearlo jamas
 * @param holdId hold nuevo tomado en la misma TX del reintento
 * @param doctorStaffId medico al que se atribuye la venta
 * @param depositCents anticipo en centavos de MXN (el de la politica, I2)
 * @param validUntil {@code expires_at} del hold nuevo, UTC, sin margen (I12/N-22)
 */
public record PaymentRetryRequestedEvent(
        UUID eventId,
        UUID clinicId,
        UUID requestId,
        UUID intentId,
        UUID holdId,
        UUID doctorStaffId,
        int attemptNumber,
        long depositCents,
        Instant validUntil,
        Instant occurredAt
) {}
