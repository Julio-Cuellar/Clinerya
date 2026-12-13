package com.jclinical.payments.domain.intent;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Lectura de un {@code payment_intents} con lo que B14 necesita. {@code primaryTransactionId} es la
 * transacción primaria conocida: la del ledger o, si el ledger aún no la tiene (Gate 1), la de la
 * columna {@code pey_transaction_id}. {@code paidAmountCents}/{@code paidAt} son las columnas del
 * cobro primario. Montos en centavos; instantes UTC.
 */
public record IntentSnapshot(
        UUID id,
        UUID clinicId,
        UUID appointmentRequestId,
        int attemptNumber,
        UUID holdId,
        PaymentIntentStatus status,
        String chargeId,
        long amountCents,
        String currency,
        Instant expiresAt,
        String primaryTransactionId,
        Long paidAmountCents,
        Instant paidAt,
        String failureReason) {

    public IntentSnapshot {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(clinicId, "clinicId");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(currency, "currency");
    }

    /** @return {@code true} si ya hay un pago registrado (transacción primaria o columnas de cobro). */
    public boolean hasRecordedPayment() {
        return primaryTransactionId != null || (paidAt != null && paidAmountCents != null);
    }

    public IntentSnapshot withId(UUID newId) {
        return new IntentSnapshot(newId, clinicId, appointmentRequestId, attemptNumber, holdId, status, chargeId,
                amountCents, currency, expiresAt, primaryTransactionId, paidAmountCents, paidAt, failureReason);
    }

    public IntentSnapshot withStatus(PaymentIntentStatus newStatus) {
        return new IntentSnapshot(id, clinicId, appointmentRequestId, attemptNumber, holdId, newStatus, chargeId,
                amountCents, currency, expiresAt, primaryTransactionId, paidAmountCents, paidAt, failureReason);
    }

    public IntentSnapshot withPrimaryTransactionId(String transactionId) {
        return new IntentSnapshot(id, clinicId, appointmentRequestId, attemptNumber, holdId, status, chargeId,
                amountCents, currency, expiresAt, transactionId, paidAmountCents, paidAt, failureReason);
    }

    public IntentSnapshot withHoldId(UUID newHoldId) {
        return new IntentSnapshot(id, clinicId, appointmentRequestId, attemptNumber, newHoldId, status, chargeId,
                amountCents, currency, expiresAt, primaryTransactionId, paidAmountCents, paidAt, failureReason);
    }

    /** @return copia con el cobro primario ({@code transactionId} puede ser nulo: columnas sin id de transacción). */
    public IntentSnapshot withPayment(String transactionId, long paidCents, Instant paidInstant) {
        return new IntentSnapshot(id, clinicId, appointmentRequestId, attemptNumber, holdId, status, chargeId,
                amountCents, currency, expiresAt, transactionId, paidCents, paidInstant, failureReason);
    }

    /** @return copia con el id del cobro de Pey (B8 lo enlaza cuando el intent estaba en {@code UNKNOWN}). */
    public IntentSnapshot withChargeId(String newChargeId) {
        return new IntentSnapshot(id, clinicId, appointmentRequestId, attemptNumber, holdId, status, newChargeId,
                amountCents, currency, expiresAt, primaryTransactionId, paidAmountCents, paidAt, failureReason);
    }

    /** @return copia con otro código de motivo ({@code failure_reason}). */
    public IntentSnapshot withFailureReason(String reason) {
        return new IntentSnapshot(id, clinicId, appointmentRequestId, attemptNumber, holdId, status, chargeId,
                amountCents, currency, expiresAt, primaryTransactionId, paidAmountCents, paidAt, reason);
    }
}
