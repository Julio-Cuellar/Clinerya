package com.jclinical.payments.domain.refund;

/** Conciliación de una transacción: lo cobrado frente a lo devuelto acumulado (sin contar los FAILED). */
public record RefundReconciliation(String transactionId, long chargedCents, long refundedCents) {

    /** @return {@code true} si lo devuelto acumulado no excede el cobro. */
    public boolean consistent() {
        return refundedCents <= chargedCents;
    }
}
