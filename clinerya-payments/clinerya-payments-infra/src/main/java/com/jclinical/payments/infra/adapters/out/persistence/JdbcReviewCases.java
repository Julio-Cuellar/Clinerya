package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.review.AccountingDisposition;
import com.jclinical.payments.domain.review.CaseLogEntry;
import com.jclinical.payments.domain.review.CaseOpenResult;
import com.jclinical.payments.domain.review.ReviewCase;
import com.jclinical.payments.domain.review.ReviewCasePort;
import com.jclinical.payments.domain.review.ReviewCaseStatus;
import com.jclinical.payments.domain.review.ReviewCaseType;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Casos de revisión y su bitácora (M-casos). La unicidad por transacción y tipo (o por intent y tipo
 * sin transacción) la imponen los índices únicos; {@code ON CONFLICT DO NOTHING} hace que abrir un
 * caso dos veces sea inofensivo y que solo quien lo crea escriba el renglón de bitácora.
 */
public class JdbcReviewCases implements ReviewCasePort {

    static final String COLUMNS = """
            id, clinic_id, intent_id, transaction_id, case_type, status, accounting_disposition, note,
            opened_at, resolved_at, resolution_note
            """;

    private static final String INSERT_CASE = """
            INSERT INTO payments.payment_review_cases
                (id, clinic_id, intent_id, transaction_id, case_type, status, accounting_disposition, note, opened_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT DO NOTHING
            """;

    static final String INSERT_LOG = """
            INSERT INTO payments.payment_review_case_log
                (case_id, action, actor_staff_id, actor_role, from_status, to_status, note, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private static final String SELECT_BY_ID =
            "SELECT " + COLUMNS + " FROM payments.payment_review_cases WHERE id = ?";

    private static final String SELECT_BY_TRANSACTION_AND_TYPE = "SELECT " + COLUMNS
            + " FROM payments.payment_review_cases WHERE transaction_id = ? AND case_type = ?";

    private static final String SELECT_BY_INTENT_AND_TYPE = "SELECT " + COLUMNS
            + " FROM payments.payment_review_cases WHERE intent_id = ? AND case_type = ? AND transaction_id IS NULL";

    private static final String SELECT_BY_TRANSACTION = "SELECT " + COLUMNS
            + " FROM payments.payment_review_cases WHERE transaction_id = ? ORDER BY opened_at, case_type";

    protected final JdbcTemplate jdbc;

    public JdbcReviewCases(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public CaseOpenResult openIfAbsent(ReviewCase newCase, CaseLogEntry openedEntry) {
        int inserted = jdbc.update(INSERT_CASE, newCase.id(), newCase.clinicId(), newCase.intentId(),
                newCase.transactionId(), newCase.type().name(), newCase.status().name(),
                newCase.disposition() == null ? null : newCase.disposition().name(), newCase.note(),
                Timestamp.from(newCase.openedAt()));
        if (inserted == 1) {
            appendLog(openedEntry);
            return new CaseOpenResult(newCase, true);
        }
        List<ReviewCase> existing = newCase.transactionId() != null
                ? jdbc.query(SELECT_BY_TRANSACTION_AND_TYPE, (rs, rowNum) -> map(rs), newCase.transactionId(),
                        newCase.type().name())
                : jdbc.query(SELECT_BY_INTENT_AND_TYPE, (rs, rowNum) -> map(rs), newCase.intentId(),
                        newCase.type().name());
        if (existing.isEmpty()) {
            throw new IllegalStateException("El caso no se insertó y tampoco existe: conflicto con otro índice único");
        }
        return new CaseOpenResult(existing.get(0), false);
    }

    @Override
    public Optional<ReviewCase> findById(UUID caseId) {
        return jdbc.query(SELECT_BY_ID, (rs, rowNum) -> map(rs), caseId).stream().findFirst();
    }

    @Override
    public List<ReviewCase> findByTransaction(String transactionId) {
        return jdbc.query(SELECT_BY_TRANSACTION, (rs, rowNum) -> map(rs), transactionId);
    }

    void appendLog(CaseLogEntry entry) {
        jdbc.update(INSERT_LOG, entry.caseId(), entry.action(), entry.actorStaffId(), entry.actorRole(),
                entry.fromStatus(), entry.toStatus(), entry.note(), Timestamp.from(entry.at()));
    }

    static ReviewCase map(ResultSet rs) throws SQLException {
        String disposition = rs.getString("accounting_disposition");
        Timestamp resolvedAt = rs.getTimestamp("resolved_at");
        Instant resolved = resolvedAt == null ? null : resolvedAt.toInstant();
        return new ReviewCase(
                rs.getObject("id", UUID.class),
                rs.getObject("clinic_id", UUID.class),
                rs.getObject("intent_id", UUID.class),
                rs.getString("transaction_id"),
                ReviewCaseType.valueOf(rs.getString("case_type")),
                ReviewCaseStatus.valueOf(rs.getString("status")),
                disposition == null ? null : AccountingDisposition.valueOf(disposition),
                rs.getString("note"),
                rs.getTimestamp("opened_at").toInstant(),
                resolved,
                rs.getString("resolution_note"));
    }
}
