package com.jclinical.payments.domain.refund;

import com.jclinical.payments.domain.ledger.PaymentTransaction;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Reembolsos ({@code payment_refunds}, {@code payment_refund_history}); la transacción cobrada vive en el ledger. */
public interface PaymentRefundPort {

    /**
     * Lee la transacción del ledger y toma su fila con {@code SELECT … FOR UPDATE} (sin modificarla)
     * para serializar los reembolsos de la misma transacción mientras se comprueba el tope.
     */
    Optional<PaymentTransaction> lockTransaction(String transactionId);

    /** @return suma de centavos de los reembolsos de la transacción que no están {@code FAILED}. */
    long sumActiveRefunds(String transactionId);

    Optional<PaymentRefund> findByKey(String idempotencyKey);

    Optional<PaymentRefund> findById(UUID refundId);

    /** Inserta el reembolso y su primer renglón de historial. */
    void insert(PaymentRefund refund, RefundHistoryEntry first);

    /** CAS {@code UPDATE … WHERE refund_id = ? AND status = :expected}; {@code true} si afectó 1 fila. */
    boolean compareAndSetStatus(UUID refundId, RefundStatus expected, RefundStatus next, String externalReference);

    void appendHistory(RefundHistoryEntry entry);

    List<RefundHistoryEntry> history(UUID refundId);

    /** @return transacciones cuyo reembolso acumulado (sin fallidos) excede el cobro; debe estar vacío. */
    List<String> findOverRefundedTransactionIds();
}
