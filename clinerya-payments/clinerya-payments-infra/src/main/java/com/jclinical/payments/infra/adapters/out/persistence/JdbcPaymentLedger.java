package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.ledger.LedgerAppendResult;
import com.jclinical.payments.domain.ledger.LedgerImmutableFieldMismatchException;
import com.jclinical.payments.domain.ledger.LedgerSource;
import com.jclinical.payments.domain.ledger.PaymentLedgerPort;
import com.jclinical.payments.domain.ledger.PaymentTransaction;
import com.jclinical.payments.domain.ledger.TransactionClass;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Ledger append-only {@code payments.payment_transactions} (M-casos). Este adaptador solo emite
 * {@code INSERT} y {@code SELECT}: no hay camino de código para actualizar ni borrar una fila (lo
 * comprueba {@code JdbcPaymentLedgerTest}). La idempotencia la deciden los índices únicos: el
 * {@code INSERT … ON CONFLICT DO NOTHING} no escribe si el {@code transaction_id} ya existe o si el
 * intent ya tiene una PRIMARY; después se distingue cuál fue.
 */
public class JdbcPaymentLedger implements PaymentLedgerPort {

    private static final String COLUMNS = """
            transaction_id, intent_id, clinic_id, charge_id, amount_cents, currency, paid_at, transaction_class, source
            """;

    private static final String INSERT = "INSERT INTO payments.payment_transactions (" + COLUMNS + """
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT DO NOTHING
            """;

    private static final String SELECT_BY_ID =
            "SELECT " + COLUMNS + " FROM payments.payment_transactions WHERE transaction_id = ?";

    private static final String SELECT_PRIMARY = "SELECT " + COLUMNS
            + " FROM payments.payment_transactions WHERE intent_id = ? AND transaction_class = 'PRIMARY'";

    private static final String SELECT_BY_INTENT = "SELECT " + COLUMNS
            + " FROM payments.payment_transactions WHERE intent_id = ? ORDER BY paid_at, transaction_id";

    private final JdbcTemplate jdbc;

    public JdbcPaymentLedger(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Todas las sentencias SQL del adaptador (para verificar que no actualiza ni borra). */
    static List<String> statements() {
        return List.of(INSERT, SELECT_BY_ID, SELECT_PRIMARY, SELECT_BY_INTENT);
    }

    @Override
    public LedgerAppendResult append(PaymentTransaction tx) {
        int inserted = jdbc.update(INSERT, tx.transactionId(), tx.intentId(), tx.clinicId(), tx.chargeId(),
                tx.amountCents(), tx.currency(), Timestamp.from(tx.paidAt()), tx.transactionClass().name(),
                tx.source().name());
        if (inserted == 1) {
            return LedgerAppendResult.APPENDED;
        }
        Optional<PaymentTransaction> existing = find(tx.transactionId());
        if (existing.isEmpty()) {
            // No chocó el transaction_id: fue el único parcial de PRIMARY por intent.
            return LedgerAppendResult.PRIMARY_TAKEN;
        }
        List<String> diff = existing.get().differingImmutableFields(tx);
        if (!diff.isEmpty()) {
            throw new LedgerImmutableFieldMismatchException(tx.transactionId(), diff);
        }
        return LedgerAppendResult.ALREADY_RECORDED;
    }

    @Override
    public Optional<PaymentTransaction> find(String transactionId) {
        return jdbc.query(SELECT_BY_ID, (rs, rowNum) -> map(rs), transactionId).stream().findFirst();
    }

    @Override
    public Optional<PaymentTransaction> findPrimary(UUID intentId) {
        return jdbc.query(SELECT_PRIMARY, (rs, rowNum) -> map(rs), intentId).stream().findFirst();
    }

    @Override
    public List<PaymentTransaction> findByIntent(UUID intentId) {
        return jdbc.query(SELECT_BY_INTENT, (rs, rowNum) -> map(rs), intentId);
    }

    static PaymentTransaction map(ResultSet rs) throws SQLException {
        return new PaymentTransaction(
                rs.getString("transaction_id"),
                rs.getObject("intent_id", UUID.class),
                rs.getObject("clinic_id", UUID.class),
                rs.getString("charge_id"),
                rs.getLong("amount_cents"),
                rs.getString("currency"),
                rs.getTimestamp("paid_at").toInstant(),
                TransactionClass.valueOf(rs.getString("transaction_class")),
                LedgerSource.valueOf(rs.getString("source")));
    }
}
