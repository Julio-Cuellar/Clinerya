package com.jclinical.payments.domain.testsupport;

import com.jclinical.payments.domain.ledger.PaymentLedgerPort;
import com.jclinical.payments.domain.ledger.PaymentTransaction;
import com.jclinical.payments.domain.refund.PaymentRefund;
import com.jclinical.payments.domain.refund.PaymentRefundPort;
import com.jclinical.payments.domain.refund.RefundHistoryEntry;
import com.jclinical.payments.domain.refund.RefundStatus;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Doble en memoria de {@link PaymentRefundPort} sobre el ledger en memoria. */
public class InMemoryRefunds implements PaymentRefundPort {

    public final Map<UUID, PaymentRefund> refunds = new LinkedHashMap<>();
    public final List<RefundHistoryEntry> history = new ArrayList<>();
    private final PaymentLedgerPort ledger;

    public InMemoryRefunds(PaymentLedgerPort ledger) {
        this.ledger = ledger;
    }

    @Override
    public Optional<PaymentTransaction> lockTransaction(String transactionId) {
        return ledger.find(transactionId);
    }

    @Override
    public long sumActiveRefunds(String transactionId) {
        return refunds.values().stream()
                .filter(r -> r.transactionId().equals(transactionId) && r.status() != RefundStatus.FAILED)
                .mapToLong(PaymentRefund::amountCents).sum();
    }

    @Override
    public Optional<PaymentRefund> findByKey(String idempotencyKey) {
        return refunds.values().stream().filter(r -> r.idempotencyKey().equals(idempotencyKey)).findFirst();
    }

    @Override
    public Optional<PaymentRefund> findById(UUID refundId) {
        return Optional.ofNullable(refunds.get(refundId));
    }

    @Override
    public void insert(PaymentRefund refund, RefundHistoryEntry first) {
        refunds.put(refund.refundId(), refund);
        history.add(first);
    }

    @Override
    public boolean compareAndSetStatus(UUID refundId, RefundStatus expected, RefundStatus next, String externalReference) {
        PaymentRefund current = refunds.get(refundId);
        if (current == null || current.status() != expected) {
            return false;
        }
        refunds.put(refundId, current.withStatus(next, externalReference));
        return true;
    }

    @Override
    public void appendHistory(RefundHistoryEntry entry) {
        history.add(entry);
    }

    @Override
    public List<RefundHistoryEntry> history(UUID refundId) {
        return history.stream().filter(h -> h.refundId().equals(refundId)).toList();
    }

    @Override
    public List<String> findOverRefundedTransactionIds() {
        return ledger instanceof InMemoryPaymentsStore store
                ? store.ledger.keySet().stream().filter(t -> sumActiveRefunds(t) > store.ledger.get(t).amountCents()).toList()
                : List.of();
    }
}
