package com.jclinical.payments.domain.refund;

/** La transacción a reembolsar no está en el ledger. */
public class RefundTransactionNotFoundException extends IllegalArgumentException {

    public RefundTransactionNotFoundException(String transactionId) {
        super("La transacción " + transactionId + " no está en el ledger");
    }
}
