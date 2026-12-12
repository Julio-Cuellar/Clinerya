package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.ledger.PaymentTransaction;
import com.jclinical.payments.domain.refund.PaymentRefund;
import com.jclinical.payments.domain.refund.PaymentRefundPort;
import com.jclinical.payments.domain.refund.RefundHistoryEntry;
import com.jclinical.payments.domain.refund.RefundStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Reembolsos ({@code payment_refunds}) e historial ({@code payment_refund_history}). El tope contra
 * el cobro se comprueba con la fila del ledger bloqueada {@code FOR UPDATE} (sin modificarla), de
 * modo que dos reembolsos simultáneos de la misma transacción se serializan.
 */
public class JdbcPaymentRefunds implements PaymentRefundPort {

    private static final String LOCK_TRANSACTION = """
            SELECT transaction_id, intent_id, clinic_id, charge_id, amount_cents, currency, paid_at,
                   transaction_class, source
            FROM payments.payment_transactions
            WHERE transaction_id = ?
            FOR UPDATE""";

    private static final String SUM_ACTIVE = """
            SELECT COALESCE(SUM(amount_cents), 0) FROM payments.payment_refunds
            WHERE transaction_id = ? AND status <> 'FAILED'
            """;

    private static final String REFUND_COLUMNS = """
            refund_id, idempotency_key, transaction_id, amount_cents, currency, refunded_at, external_reference,
            actor_staff_id, status
            """;

    private static final String INSERT = "INSERT INTO payments.payment_refunds (" + REFUND_COLUMNS
            + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";

    private static final String CAS = """
            UPDATE payments.payment_refunds
            SET status = ?, external_reference = COALESCE(?, external_reference), updated_at = now()
            WHERE refund_id = ? AND status = ?
            """;

    private static final String INSERT_HISTORY = """
            INSERT INTO payments.payment_refund_history (refund_id, status, actor_staff_id, note, created_at)
            VALUES (?, ?, ?, ?, ?)
            """;

    private static final String OVER_REFUNDED = """
            SELECT t.transaction_id FROM payments.payment_transactions t
            WHERE (SELECT COALESCE(SUM(r.amount_cents), 0) FROM payments.payment_refunds r
                   WHERE r.transaction_id = t.transaction_id AND r.status <> 'FAILED') > t.amount_cents
            ORDER BY t.transaction_id
            """;

    private final JdbcTemplate jdbc;

    public JdbcPaymentRefunds(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<PaymentTransaction> lockTransaction(String transactionId) {
        return jdbc.query(LOCK_TRANSACTION, (rs, rowNum) -> JdbcPaymentLedger.map(rs), transactionId)
                .stream().findFirst();
    }

    @Override
    public long sumActiveRefunds(String transactionId) {
        Long sum = jdbc.queryForObject(SUM_ACTIVE, Long.class, transactionId);
        return sum == null ? 0L : sum;
    }

    @Override
    public Optional<PaymentRefund> findByKey(String idempotencyKey) {
        return jdbc.query("SELECT " + REFUND_COLUMNS + " FROM payments.payment_refunds WHERE idempotency_key = ?",
                (rs, rowNum) -> map(rs), idempotencyKey).stream().findFirst();
    }

    @Override
    public Optional<PaymentRefund> findById(UUID refundId) {
        return jdbc.query("SELECT " + REFUND_COLUMNS + " FROM payments.payment_refunds WHERE refund_id = ?",
                (rs, rowNum) -> map(rs), refundId).stream().findFirst();
    }

    @Override
    public void insert(PaymentRefund refund, RefundHistoryEntry first) {
        jdbc.update(INSERT, refund.refundId(), refund.idempotencyKey(), refund.transactionId(), refund.amountCents(),
                refund.currency(), Timestamp.from(refund.refundedAt()), refund.externalReference(),
                refund.actorStaffId(), refund.status().name());
        appendHistory(first);
    }

    @Override
    public boolean compareAndSetStatus(UUID refundId, RefundStatus expected, RefundStatus next,
                                       String externalReference) {
        return jdbc.update(CAS, next.name(), externalReference, refundId, expected.name()) == 1;
    }

    @Override
    public void appendHistory(RefundHistoryEntry entry) {
        jdbc.update(INSERT_HISTORY, entry.refundId(), entry.status().name(), entry.actorStaffId(), entry.note(),
                Timestamp.from(entry.at()));
    }

    @Override
    public List<RefundHistoryEntry> history(UUID refundId) {
        return jdbc.query("""
                SELECT refund_id, status, actor_staff_id, note, created_at
                FROM payments.payment_refund_history WHERE refund_id = ? ORDER BY id
                """, (rs, rowNum) -> new RefundHistoryEntry(rs.getObject("refund_id", UUID.class),
                RefundStatus.valueOf(rs.getString("status")), rs.getObject("actor_staff_id", UUID.class),
                rs.getString("note"), rs.getTimestamp("created_at").toInstant()), refundId);
    }

    @Override
    public List<String> findOverRefundedTransactionIds() {
        return jdbc.queryForList(OVER_REFUNDED, String.class);
    }

    static PaymentRefund map(ResultSet rs) throws SQLException {
        return new PaymentRefund(
                rs.getObject("refund_id", UUID.class),
                rs.getString("idempotency_key"),
                rs.getString("transaction_id"),
                rs.getLong("amount_cents"),
                rs.getString("currency"),
                rs.getTimestamp("refunded_at").toInstant(),
                rs.getString("external_reference"),
                rs.getObject("actor_staff_id", UUID.class),
                RefundStatus.valueOf(rs.getString("status")));
    }
}
