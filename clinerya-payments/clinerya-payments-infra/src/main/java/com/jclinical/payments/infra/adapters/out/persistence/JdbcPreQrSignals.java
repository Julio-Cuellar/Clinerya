package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.fraud.FraudAssessmentPort.PreQrSignals;
import com.jclinical.payments.domain.issuance.PreQrSignalsPort;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Senales PRE_QR calculadas con los intents de Payments (solo lectura, sin bloqueos). Aproximaciones documentadas:
 * <ul>
 *   <li>{@code patientUnpaidIntents24h}: intents del paciente creados en 24 h con un QR emitido que no se pago
 *       ({@code ISSUED, UNKNOWN, EXPIRED, CANCELLED, CLOSED}), sin contar el que se evalua.</li>
 *   <li>{@code patientExpiredHolds7d}: Payments no ve los holds; se usan los intents {@code EXPIRED} de 7 dias.</li>
 *   <li>{@code patientPaidIntents30d}: {@code PAID} o {@code RISK_PENDING} en 30 dias.</li>
 *   <li>{@code clinicActiveIntents10m}: intents de la clinica creados en 10 min y aun en curso.</li>
 *   <li>{@code clinicAvgDepositCents}: promedio (centavos, redondeado) de los {@code PAID} de 90 dias; 0 si no hay.</li>
 *   <li>{@code isNewPatient}: el seudonimo nunca ha pagado en la clinica.</li>
 * </ul>
 */
public class JdbcPreQrSignals implements PreQrSignalsPort {

    private static final String SQL = """
            SELECT
              (SELECT count(*) FROM payments.payment_intents
                WHERE clinic_id = ? AND patient_hmac = ? AND id <> ? AND created_at >= ?
                  AND status IN ('ISSUED', 'UNKNOWN', 'EXPIRED', 'CANCELLED', 'CLOSED')) AS unpaid_24h,
              (SELECT count(*) FROM payments.payment_intents
                WHERE clinic_id = ? AND patient_hmac = ? AND id <> ? AND created_at >= ?
                  AND status = 'EXPIRED') AS expired_7d,
              (SELECT count(*) FROM payments.payment_intents
                WHERE clinic_id = ? AND patient_hmac = ? AND id <> ? AND created_at >= ?
                  AND status IN ('PAID', 'RISK_PENDING')) AS paid_30d,
              (SELECT count(*) FROM payments.payment_intents
                WHERE clinic_id = ? AND id <> ? AND created_at >= ?
                  AND status IN ('ASSESSING', 'ISSUING', 'ISSUED', 'UNKNOWN', 'RISK_PENDING')) AS active_10m,
              (SELECT COALESCE(round(avg(amount_cents)), 0) FROM payments.payment_intents
                WHERE clinic_id = ? AND status = 'PAID' AND created_at >= ?) AS avg_deposit,
              EXISTS (SELECT 1 FROM payments.payment_intents
                       WHERE clinic_id = ? AND patient_hmac = ? AND status IN ('PAID', 'RISK_PENDING')) AS has_paid
            """;

    private final JdbcTemplate jdbc;

    public JdbcPreQrSignals(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public PreQrSignals signals(UUID clinicId, String patientHmac, UUID intentId, Instant now) {
        Timestamp day = Timestamp.from(now.minus(Duration.ofHours(24)));
        Timestamp week = Timestamp.from(now.minus(Duration.ofDays(7)));
        Timestamp month = Timestamp.from(now.minus(Duration.ofDays(30)));
        Timestamp tenMinutes = Timestamp.from(now.minus(Duration.ofMinutes(10)));
        Timestamp quarter = Timestamp.from(now.minus(Duration.ofDays(90)));
        return jdbc.queryForObject(SQL, (rs, row) -> new PreQrSignals(
                rs.getInt("unpaid_24h"), rs.getInt("expired_7d"), rs.getInt("paid_30d"), rs.getInt("active_10m"),
                rs.getLong("avg_deposit"), !rs.getBoolean("has_paid")),
                clinicId, patientHmac, intentId, day,
                clinicId, patientHmac, intentId, week,
                clinicId, patientHmac, intentId, month,
                clinicId, intentId, tenMinutes,
                clinicId, quarter,
                clinicId, patientHmac);
    }
}
