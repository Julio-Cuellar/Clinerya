package com.jclinical.core.events;

import java.time.Instant;
import java.util.UUID;

/**
 * {@code payment.codi.confirmed}: el intento llego a {@code PAID} (webhook valido + antifraude ALLOW). Productor: B9.
 * Consumidores: Automation (A5: agenda la cita) y Cash (B10: ticket PEY). Sin PII (I9). Monto en centavos de MXN
 * (I1), {@code paidAt} en UTC. Deduplicado por {@code eventId} (I6).
 */
public record PaymentCodiConfirmedEvent(
        UUID eventId,
        UUID clinicId,
        UUID requestId,
        UUID intentId,
        int attemptNumber,
        long amountCents,
        Instant paidAt,
        Instant occurredAt
) {}
