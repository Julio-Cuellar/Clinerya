package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.intent.IntentSnapshot;
import com.jclinical.payments.domain.intent.PaymentIntentPort;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Lectura y compare-and-set de {@code payments.payment_intents}. {@code lockAndFind} toma la fila con
 * {@code FOR UPDATE} (último recurso del orden de §6.1) y resuelve la transacción primaria: la del
 * ledger si existe, si no la columna {@code pey_transaction_id} (Gate 1, antes del backfill).
 */
public class JdbcPaymentIntents implements PaymentIntentPort {

    static final String SNAPSHOT_COLUMNS = """
            i.id, i.clinic_id, i.appointment_request_id, i.attempt_number, i.hold_id, i.status,
            i.pey_charge_id, i.amount_cents, i.currency, i.expires_at,
            COALESCE((SELECT t.transaction_id FROM payments.payment_transactions t
                      WHERE t.intent_id = i.id AND t.transaction_class = 'PRIMARY'),
                     i.pey_transaction_id) AS primary_transaction_id,
            i.paid_amount_cents, i.paid_at, i.failure_reason
            """;

    private static final String LOCK_AND_FIND = "SELECT " + SNAPSHOT_COLUMNS
            + " FROM payments.payment_intents i WHERE i.id = ? FOR UPDATE OF i";

    private static final String CAS = """
            UPDATE payments.payment_intents
            SET status = ?, updated_at = now(), version = version + 1
            WHERE id = ? AND status = ?
            """;

    private static final String CAS_WITH_REASON = """
            UPDATE payments.payment_intents
            SET status = ?, failure_reason = ?, updated_at = now(), version = version + 1
            WHERE id = ? AND status = ?
            """;

    /**
     * Override D5: la guarda O-Q (pago liquidado registrado) vive también en el {@code WHERE}. Completa
     * las columnas de cobro desde la transacción primaria del ledger porque {@code PAID} las exige
     * ({@code ck_payment_intents_paid_has_amount}).
     */
    private static final String OVERRIDE_TO_PAID = """
            UPDATE payments.payment_intents i
            SET status = 'PAID',
                paid_amount_cents = COALESCE(i.paid_amount_cents, p.amount_cents),
                paid_at = COALESCE(i.paid_at, p.paid_at),
                pey_transaction_id = COALESCE(i.pey_transaction_id, p.transaction_id),
                updated_at = now(), version = i.version + 1
            FROM (SELECT CAST(? AS uuid) AS intent_id) x
            LEFT JOIN payments.payment_transactions p
                   ON p.intent_id = x.intent_id AND p.transaction_class = 'PRIMARY'
            WHERE i.id = x.intent_id AND i.status = 'REVIEW_REQUIRED'
              AND (p.transaction_id IS NOT NULL OR (i.paid_at IS NOT NULL AND i.paid_amount_cents IS NOT NULL))
            """;

    private static final String REVIEW_WITHOUT_CASE = "SELECT " + SNAPSHOT_COLUMNS + """
             FROM payments.payment_intents i
            WHERE i.status = 'REVIEW_REQUIRED'
              AND NOT EXISTS (SELECT 1 FROM payments.payment_review_cases c WHERE c.intent_id = i.id)
            ORDER BY i.updated_at, i.id
            LIMIT ?
            """;

    protected final JdbcTemplate jdbc;

    public JdbcPaymentIntents(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<IntentSnapshot> lockAndFind(UUID intentId) {
        return jdbc.query(LOCK_AND_FIND, (rs, rowNum) -> map(rs), intentId).stream().findFirst();
    }

    @Override
    public boolean compareAndSetStatus(UUID intentId, PaymentIntentStatus expected, PaymentIntentStatus next) {
        return jdbc.update(CAS, next.name(), intentId, expected.name()) == 1;
    }

    @Override
    public boolean compareAndSetStatus(UUID intentId, PaymentIntentStatus expected, PaymentIntentStatus next,
            String failureReason) {
        return jdbc.update(CAS_WITH_REASON, next.name(), failureReason, intentId, expected.name()) == 1;
    }

    @Override
    public boolean overrideReviewToPaid(UUID intentId) {
        return jdbc.update(OVERRIDE_TO_PAID, intentId) == 1;
    }

    @Override
    public List<IntentSnapshot> findReviewRequiredWithoutCase(int limit) {
        return jdbc.query(REVIEW_WITHOUT_CASE, (rs, rowNum) -> map(rs), limit);
    }

    static IntentSnapshot map(ResultSet rs) throws SQLException {
        Timestamp expires = rs.getTimestamp("expires_at");
        Timestamp paid = rs.getTimestamp("paid_at");
        return new IntentSnapshot(
                rs.getObject("id", UUID.class),
                rs.getObject("clinic_id", UUID.class),
                rs.getObject("appointment_request_id", UUID.class),
                rs.getInt("attempt_number"),
                rs.getObject("hold_id", UUID.class),
                PaymentIntentStatus.fromDatabase(rs.getString("status")),
                rs.getString("pey_charge_id"),
                rs.getLong("amount_cents"),
                rs.getString("currency"),
                expires == null ? null : expires.toInstant(),
                rs.getString("primary_transaction_id"),
                rs.getObject("paid_amount_cents", Long.class),
                paid == null ? null : paid.toInstant(),
                rs.getString("failure_reason"));
    }

}
