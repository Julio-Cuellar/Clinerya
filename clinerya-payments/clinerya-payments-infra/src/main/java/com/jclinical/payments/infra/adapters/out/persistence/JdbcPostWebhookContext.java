package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.fraud.FraudAssessmentPort.Channel;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.PostSignals;
import com.jclinical.payments.domain.fraud.PostWebhookContext;
import com.jclinical.payments.domain.fraud.PostWebhookContextPort;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Lee el contexto POST_WEBHOOK de un intent: canal, seudónimo del paciente y las tres señales del contrato
 * antifraude v1.0. Solo lectura, en la transacción de B8. Sin PII: {@code patient_hmac} es un HMAC.
 *
 * <ul>
 *   <li>{@code previousWebhooksForIntent}: <b>otras transacciones</b> del mismo cobro, recibidas antes que este
 *       webhook (por {@code received_at}, desempate por {@code webhook_id}); las filas {@code DUPLICATE} y
 *       {@code UNPARSEABLE} (re-notificaciones de la misma transacción) y los avisos de otras clínicas no cuentan.
 *       Mayor que 0 dispara la regla
 *       DUPLICATE_PAYMENT_WEBHOOK, así que contar de más bloquearía un pago legítimo.</li>
 *   <li>{@code patientPaidIntents24h}: otros intents del mismo paciente (misma clínica y {@code patient_hmac}) con
 *       cobro primario en el ledger en las últimas 24 h.</li>
 *   <li>{@code clinicAvgDepositCents}: promedio (centavos, entero) de {@code amount_cents} de los intents
 *       {@code PAID} de la clínica en los últimos 30 días; 0 si no hay.</li>
 * </ul>
 */
public class JdbcPostWebhookContext implements PostWebhookContextPort {

    static final Duration PATIENT_WINDOW = Duration.ofHours(24);
    static final Duration CLINIC_WINDOW = Duration.ofDays(30);

    private static final String INTENT = """
            SELECT channel, TRIM(patient_hmac) AS patient_hmac, clinic_id
            FROM payments.payment_intents WHERE id = ?
            """;

    private static final String PREVIOUS_WEBHOOKS = """
            SELECT count(DISTINCT p.transaction_id)
            FROM payments.pey_webhook_inbox cur
            JOIN payments.pey_webhook_inbox p
              ON p.charge_id = cur.charge_id
             AND p.transaction_id IS NOT NULL
             AND p.transaction_id <> cur.transaction_id
             AND p.status NOT IN ('DUPLICATE', 'UNPARSEABLE')
             AND (p.clinic_id IS NULL OR p.clinic_id = ?)
             AND (p.received_at, p.webhook_id) < (cur.received_at, cur.webhook_id)
            WHERE cur.webhook_id = ? AND cur.charge_id IS NOT NULL
            """;

    private static final String PATIENT_PAID = """
            SELECT count(DISTINCT o.id)
            FROM payments.payment_intents o
            JOIN payments.payment_transactions t ON t.intent_id = o.id AND t.transaction_class = 'PRIMARY'
            WHERE o.clinic_id = ? AND o.patient_hmac = ? AND o.id <> ? AND t.paid_at >= ? AND t.paid_at <= ?
            """;

    private static final String CLINIC_AVERAGE = """
            SELECT COALESCE(round(avg(amount_cents)), 0)
            FROM payments.payment_intents
            WHERE clinic_id = ? AND status = 'PAID' AND paid_at >= ? AND paid_at <= ?
            """;

    private final JdbcTemplate jdbc;

    public JdbcPostWebhookContext(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public PostWebhookContext load(UUID intentId, String webhookId, Instant now) {
        var row = jdbc.query(INTENT, (rs, n) -> new String[]{rs.getString("channel"), rs.getString("patient_hmac"),
                rs.getString("clinic_id")}, intentId).stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("El intent " + intentId + " no existe"));
        UUID clinicId = UUID.fromString(row[2]);
        String hmac = row[1];
        int previous = count(PREVIOUS_WEBHOOKS, clinicId, webhookId);
        int patientPaid = count(PATIENT_PAID, clinicId, hmac, intentId, Timestamp.from(now.minus(PATIENT_WINDOW)),
                Timestamp.from(now));
        Long average = jdbc.queryForObject(CLINIC_AVERAGE, Long.class, clinicId,
                Timestamp.from(now.minus(CLINIC_WINDOW)), Timestamp.from(now));
        return new PostWebhookContext(Channel.valueOf(row[0]), hmac,
                new PostSignals(previous, patientPaid, average == null ? 0L : average));
    }

    private int count(String sql, Object... args) {
        Integer value = jdbc.queryForObject(sql, Integer.class, args);
        return value == null ? 0 : value;
    }
}
