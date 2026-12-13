package com.jclinical.payments.domain.refund;

/** Lo devuelto acumulado (sin contar fallidos) más el nuevo reembolso excedería el cobro. */
public class RefundExceedsChargeException extends IllegalStateException {

    public RefundExceedsChargeException(String transactionId, long chargedCents, long alreadyRefundedCents,
                                        long requestedCents) {
        super("El reembolso de " + requestedCents + " centavos excede el cobro de " + chargedCents
                + " de la transacción " + transactionId + " (ya devuelto: " + alreadyRefundedCents + ")");
    }
}
