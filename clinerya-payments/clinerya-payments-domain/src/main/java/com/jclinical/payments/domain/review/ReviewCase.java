package com.jclinical.payments.domain.review;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Caso de revisión ({@code payments.payment_review_cases}). {@code transactionId} es nulo cuando el
 * caso no tiene dinero (p. ej. {@code FRAUD_TIMEOUT} sin pago). {@code disposition} es nula hasta
 * que se registra; los casos con transacción no se pueden resolver sin ella. Las notas son texto
 * de un administrador: no deben contener datos personales del paciente (I9).
 */
public record ReviewCase(
        UUID id,
        UUID clinicId,
        UUID intentId,
        String transactionId,
        ReviewCaseType type,
        ReviewCaseStatus status,
        AccountingDisposition disposition,
        String note,
        Instant openedAt,
        Instant resolvedAt,
        String resolutionNote) {

    public ReviewCase {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(clinicId, "clinicId");
        Objects.requireNonNull(intentId, "intentId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(openedAt, "openedAt");
    }

    /** @return un caso nuevo y abierto, sin disposición. */
    public static ReviewCase open(UUID id, UUID clinicId, UUID intentId, String transactionId, ReviewCaseType type,
                                  String note, Instant openedAt) {
        return new ReviewCase(id, clinicId, intentId, transactionId, type, ReviewCaseStatus.OPEN, null, note,
                openedAt, null, null);
    }

    /** @return {@code true} si el caso tiene dinero asociado y por tanto exige disposición contable. */
    public boolean hasMoney() {
        return transactionId != null;
    }
}
