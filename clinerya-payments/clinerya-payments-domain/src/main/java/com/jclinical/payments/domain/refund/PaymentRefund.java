package com.jclinical.payments.domain.refund;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Reembolso de una transacción ({@code payments.payment_refunds}), fuera del ledger. Monto en
 * centavos; {@code refundedAt} es la fecha del registro (UTC); {@code externalReference} es la
 * referencia o comprobante externo del banco (nulo hasta completarse).
 */
public record PaymentRefund(
        UUID refundId,
        String idempotencyKey,
        String transactionId,
        long amountCents,
        String currency,
        Instant refundedAt,
        String externalReference,
        UUID actorStaffId,
        RefundStatus status) {

    public PaymentRefund {
        Objects.requireNonNull(refundId, "refundId");
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("idempotencyKey es obligatoria");
        }
        if (transactionId == null || transactionId.isBlank()) {
            throw new IllegalArgumentException("transactionId es obligatorio");
        }
        if (amountCents <= 0) {
            throw new IllegalArgumentException("El monto del reembolso debe ser positivo");
        }
        if (currency == null || !currency.matches("[A-Z]{3}")) {
            throw new IllegalArgumentException("currency debe ser un código de 3 letras mayúsculas");
        }
        Objects.requireNonNull(refundedAt, "refundedAt");
        Objects.requireNonNull(actorStaffId, "actorStaffId");
        Objects.requireNonNull(status, "status");
    }

    public PaymentRefund withStatus(RefundStatus next, String reference) {
        return new PaymentRefund(refundId, idempotencyKey, transactionId, amountCents, currency, refundedAt,
                reference == null ? externalReference : reference, actorStaffId, next);
    }
}
