package com.jclinical.core.events;

import java.time.Instant;
import java.util.UUID;

/**
 * {@code payment.codi.suspended}: el intento esta en {@code UNKNOWN}, {@code EXPIRED}, {@code CANCELLED} o
 * {@code REVIEW_REQUIRED}; el intent vivo sigue bloqueando reintentos y B11 abre el caso. Automation no libera el
 * hold ni cambia de estado: solo adopta el intento y avisa al paciente que se verifica su pago. Productor: B6/B9/B12.
 * Sin PII (I9); deduplicado por {@code eventId} (I6).
 *
 * @param reason codigo normalizado del motivo (sin datos personales)
 */
public record PaymentCodiSuspendedEvent(
        UUID eventId,
        UUID clinicId,
        UUID requestId,
        UUID intentId,
        int attemptNumber,
        String reason,
        Instant occurredAt
) {}
