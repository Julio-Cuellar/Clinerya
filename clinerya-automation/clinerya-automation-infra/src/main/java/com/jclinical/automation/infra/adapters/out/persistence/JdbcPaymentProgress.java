package com.jclinical.automation.infra.adapters.out.persistence;

import com.jclinical.automation.domain.model.PaymentProgressPhase;
import com.jclinical.automation.domain.ports.out.PaymentProgressPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import java.sql.Timestamp;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.UUID;

/** Fase durable por intento; terminales bloquean cualquier queued tardío o replay. */
public class JdbcPaymentProgress implements PaymentProgressPort {
    private final JdbcTemplate jdbc;
    public JdbcPaymentProgress(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    public boolean advance(UUID intentId, int attemptNumber, UUID requestId, PaymentProgressPhase phase, Instant deadline) {
        String sql = """
                INSERT INTO automation.payment_progress(intent_id, attempt_number, request_id, phase, acceptance_deadline, updated_at)
                VALUES (?, ?, ?, ?, ?, now())
                ON CONFLICT (intent_id, attempt_number) DO UPDATE
                   SET phase = EXCLUDED.phase, acceptance_deadline = COALESCE(EXCLUDED.acceptance_deadline,
                       automation.payment_progress.acceptance_deadline), updated_at = now()
                 WHERE (automation.payment_progress.phase = 'QUEUED' AND EXCLUDED.phase <> 'QUEUED')
                    OR (automation.payment_progress.phase = 'SUSPENDED' AND EXCLUDED.phase IN ('FAILED', 'ISSUED'))
                    OR (automation.payment_progress.phase = 'FAILED' AND EXCLUDED.phase = 'ISSUED')
                """;
        int changed = jdbc.update(sql, intentId, attemptNumber, requestId, phase.name(),
                deadline == null ? null : Timestamp.from(deadline));
        boolean adopted = changed > 0 || jdbc.query("SELECT phase FROM automation.payment_progress WHERE intent_id = ? AND attempt_number = ?",
                (ResultSetExtractor<Boolean>) rs -> rs.next() && rs.getString(1).equals(phase.name()), intentId, attemptNumber);
        if (!adopted) return false;
        if (phase != PaymentProgressPhase.QUEUED) cancelQueuedMessage(intentId, attemptNumber);
        return true;
    }

    @Override
    public boolean isCurrentQueued(UUID intentId, int attemptNumber, Instant now) {
        return jdbc.query("SELECT 1 FROM automation.payment_progress WHERE intent_id = ? AND attempt_number = ? " +
                        "AND phase = 'QUEUED' AND acceptance_deadline > ?", (ResultSetExtractor<Boolean>) rs -> rs.next(), intentId, attemptNumber,
                Timestamp.from(now));
    }

    @Override
    public boolean isCurrentIssued(UUID intentId, int attemptNumber) {
        return jdbc.query("SELECT 1 FROM automation.payment_progress WHERE intent_id = ? AND attempt_number = ? " +
                "AND phase = 'ISSUED'", (ResultSetExtractor<Boolean>) rs -> rs.next(), intentId, attemptNumber);
    }

    private void cancelQueuedMessage(UUID intentId, int attemptNumber) {
        jdbc.update("""
                UPDATE automation.outbound_messages
                   SET status = 'FAILED', last_error = 'PAYMENT_PROGRESS_SUPERSEDED', failed_at = now(),
                       image_png = NULL, image_caption = NULL
                 WHERE payment_intent_id = ? AND payment_attempt = ?
                   AND queued_progress = TRUE AND status = 'PENDING'
                """, intentId, attemptNumber);
    }
}
