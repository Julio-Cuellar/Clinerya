package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.fraud.FraudAssessmentPort.FraudAssessmentCompleted;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.PostReason;
import com.jclinical.payments.domain.fraud.FraudReviewPort;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.util.UUID;

/**
 * Bitácora {@code payments.fraud_reviews} de la etapa POST_WEBHOOK. La idempotencia (E6) la decide el índice único
 * parcial {@code ux_fraud_reviews_post_webhook_correlation}: {@code INSERT … ON CONFLICT DO NOTHING}; no hay
 * lectura previa, así que dos entregas simultáneas del mismo {@code completed} producen una sola fila.
 */
public class JdbcFraudReviews implements FraudReviewPort {

    private static final String INSERT = """
            INSERT INTO payments.fraud_reviews
                (id, payment_intent_id, clinic_id, stage, correlation_event_id, decision, score, reason_codes,
                 policy_version, schema_version, evaluated_at)
            VALUES (?, ?, ?, 'POST_WEBHOOK', ?, ?, ?, string_to_array(?, ','), ?, ?, ?)
            ON CONFLICT DO NOTHING
            """;

    private final JdbcTemplate jdbc;

    public JdbcFraudReviews(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean recordPostWebhook(FraudAssessmentCompleted completed) {
        String reasons = String.join(",", completed.reasonCodes().stream().map(PostReason::name).toList());
        return jdbc.update(INSERT, UUID.randomUUID(), completed.paymentIntentId(), completed.clinicId(),
                completed.correlationEventId(), completed.decision().name(), completed.score(),
                reasons.isEmpty() ? "" : reasons, completed.policyVersion(), completed.schemaVersion(),
                Timestamp.from(completed.evaluatedAt().toInstant())) == 1;
    }
}
