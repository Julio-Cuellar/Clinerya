package com.jclinical.payments.domain.digital;

import java.time.Instant;
import java.util.UUID;

/**
 * Accion del personal sobre un pago digital ({@code payments.payment_staff_actions}). Sin PII: solo ids.
 * Importes en centavos enteros; instantes en UTC. {@code idempotencyKey} es unica por clinica y
 * {@code requestHash} detecta la misma llave con un cuerpo distinto (-> conflicto, nunca una segunda accion).
 */
public record PaymentStaffAction(
        UUID id,
        UUID clinicId,
        UUID intentId,
        Kind kind,
        String idempotencyKey,
        String requestHash,
        UUID actorUserId,
        String note,
        Long confirmedAmountCents,
        boolean riskAcknowledged,
        Status status,
        String outcomeCode,
        Instant createdAt,
        Instant updatedAt
) {
    /** Tipos de accion. Fase 2 solo usa {@code RESEND_QR}; el resto se reserva para las fases 3 y 4. */
    public enum Kind { RESEND_QR, REISSUE_QR, REISSUE_AFTER_UNKNOWN, CASE_RESOLVE, CASE_DISPOSITION, CASE_CLOSE_UNPAID }

    /** {@code REQUESTED} -> {@code COMPLETED} | {@code REJECTED}; nunca se sale de un estado final. */
    public enum Status { REQUESTED, COMPLETED, REJECTED }
}
