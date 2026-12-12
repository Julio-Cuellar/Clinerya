package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.intent.IntentSettlementPort;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.ledger.PaymentTransaction;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.util.UUID;

/**
 * Cierre del intent (B9 y la revisión de B8): estado + cobro primario en una sola sentencia con compare-and-set
 * sobre el estado esperado (I3). Montos en centavos; {@code paid_at} en UTC. No escribe
 * {@code payment_transactions}.
 *
 * <p>Si el cobro primario ya estaba escrito en el intent (p. ej. por el backfill de M-casos) no se sobrescribe:
 * {@code COALESCE} conserva el valor existente.
 */
public class JdbcIntentSettlement implements IntentSettlementPort {

    private static final String MARK_PAID = """
            UPDATE payments.payment_intents
            SET status = 'PAID',
                paid_amount_cents = COALESCE(paid_amount_cents, ?),
                paid_at = COALESCE(paid_at, ?),
                pey_transaction_id = COALESCE(pey_transaction_id, ?),
                failure_reason = NULL,
                updated_at = now(), version = version + 1
            WHERE id = ? AND status = 'RISK_PENDING'
            """;

    private static final String MARK_REVIEW = """
            UPDATE payments.payment_intents
            SET status = 'REVIEW_REQUIRED',
                failure_reason = ?,
                paid_amount_cents = COALESCE(paid_amount_cents, CAST(? AS bigint)),
                paid_at = COALESCE(paid_at, CAST(? AS timestamptz)),
                pey_transaction_id = COALESCE(pey_transaction_id, CAST(? AS varchar)),
                updated_at = now(), version = version + 1
            WHERE id = ? AND status = ?
            """;

    private final JdbcTemplate jdbc;

    public JdbcIntentSettlement(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean markPaid(UUID intentId, PaymentTransaction primary) {
        return jdbc.update(MARK_PAID, primary.amountCents(), Timestamp.from(primary.paidAt()),
                primary.transactionId(), intentId) == 1;
    }

    @Override
    public boolean markReviewRequired(UUID intentId, PaymentIntentStatus expected, String failureReason,
                                      PaymentTransaction primary) {
        Long amount = primary == null ? null : primary.amountCents();
        Timestamp paidAt = primary == null ? null : Timestamp.from(primary.paidAt());
        String transactionId = primary == null ? null : primary.transactionId();
        return jdbc.update(MARK_REVIEW, failureReason, amount, paidAt, transactionId, intentId, expected.name()) == 1;
    }
}
