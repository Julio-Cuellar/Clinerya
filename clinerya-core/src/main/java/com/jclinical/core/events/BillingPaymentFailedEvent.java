package com.jclinical.core.events;

import java.time.Instant;
import java.util.UUID;

/** Stripe no pudo cobrar la suscripción de la clínica; la gracia vence en {@code graceUntil}. */
public record BillingPaymentFailedEvent(
        String sourceEventId,
        UUID clinicId,
        String subscriptionId,
        String invoiceId,
        String planCode,
        Instant graceUntil,
        Instant occurredAt) {
}
