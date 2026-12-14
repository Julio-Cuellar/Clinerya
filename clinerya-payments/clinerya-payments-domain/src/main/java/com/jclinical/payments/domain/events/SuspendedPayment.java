package com.jclinical.payments.domain.events;

import java.util.Objects;
import java.util.UUID;

/**
 * Datos de {@code payment.codi.suspended}: el intent quedó en revisión con un pago posible y Automation solo debe
 * avisar al paciente que se verifica (no libera el hold ni cambia de estado). Sin datos personales (I9);
 * {@code reason} es un código normalizado ({@code AMOUNT_MISMATCH}, {@code FRAUD_REVIEW}, …).
 */
public record SuspendedPayment(UUID intentId, UUID clinicId, UUID requestId, int attemptNumber, String reason) {

    public SuspendedPayment {
        Objects.requireNonNull(intentId, "intentId");
        Objects.requireNonNull(clinicId, "clinicId");
        Objects.requireNonNull(requestId, "requestId");
        if (attemptNumber < 1) {
            throw new IllegalArgumentException("attemptNumber debe ser >= 1");
        }
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("reason es obligatorio");
        }
    }
}
