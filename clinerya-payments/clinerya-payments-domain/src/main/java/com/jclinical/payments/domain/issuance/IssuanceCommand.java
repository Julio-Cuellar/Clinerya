package com.jclinical.payments.domain.issuance;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Orden de emitir el cobro del anticipo de una solicitud. Es el contenido comun de {@code request.resolved}
 * ({@code PAYMENT_REQUIRED}) y de {@code payment.retry.requested}; no lleva datos del paciente (I9).
 *
 * @param commandId {@code eventId} del evento o del comando: llave de idempotencia ({@code consumed_commands}) y
 *                  {@code source_event_id} del intent
 * @param intentId id del intent: impuesto por Automation en un reintento; derivado del {@code eventId} en el
 *                 intento 1 ({@link PaymentEventIds#intentIdFor})
 * @param attemptNumber numero de intento (&gt;= 1); el intento 1 siempre nace de {@code request.resolved} (N-27)
 * @param depositCents anticipo en centavos de MXN (&gt; 0), el de la politica de la clinica (I2)
 * @param validUntil cota de pago: {@code expires_at} del hold, instante UTC, sin margen (I12)
 */
public record IssuanceCommand(IssuanceKind kind, UUID commandId, UUID clinicId, UUID requestId, UUID intentId,
                              UUID holdId, UUID doctorStaffId, int attemptNumber, long depositCents,
                              Instant validUntil) {

    public IssuanceCommand {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(commandId, "commandId");
        Objects.requireNonNull(clinicId, "clinicId");
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(intentId, "intentId");
        Objects.requireNonNull(holdId, "holdId");
        Objects.requireNonNull(doctorStaffId, "doctorStaffId");
        Objects.requireNonNull(validUntil, "validUntil");
        if (attemptNumber < 1) {
            throw new IllegalArgumentException("attemptNumber debe ser al menos 1");
        }
        if (depositCents <= 0) {
            throw new IllegalArgumentException("depositCents debe ser positivo (centavos)");
        }
    }

    /** Intento 1 desde {@code request.resolved}: intent y numero de intento los fija Payments. */
    public static IssuanceCommand requestResolved(UUID eventId, UUID clinicId, UUID requestId, UUID holdId,
                                                  UUID doctorStaffId, long depositCents, Instant validUntil) {
        Objects.requireNonNull(eventId, "eventId");
        return new IssuanceCommand(IssuanceKind.REQUEST_RESOLVED, eventId, clinicId, requestId,
                PaymentEventIds.intentIdFor(eventId), holdId, doctorStaffId, 1, depositCents, validUntil);
    }

    /** Intento {@code n+1} desde {@code payment.retry.requested}: el {@code intentId} lo impone Automation. */
    public static IssuanceCommand retryRequested(UUID commandId, UUID clinicId, UUID requestId, UUID intentId,
                                                 UUID holdId, UUID doctorStaffId, int attemptNumber,
                                                 long depositCents, Instant validUntil) {
        return new IssuanceCommand(IssuanceKind.RETRY_REQUESTED, commandId, clinicId, requestId, intentId, holdId,
                doctorStaffId, attemptNumber, depositCents, validUntil);
    }
}
