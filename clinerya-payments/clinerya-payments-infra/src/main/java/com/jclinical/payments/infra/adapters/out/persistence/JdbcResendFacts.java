package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.digital.ResendFactsPort;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Lee y bloquea el intent junto con la caducidad QR necesaria para decidir un reenvio seguro. */
public final class JdbcResendFacts implements ResendFactsPort {
    private final JdbcTemplate jdbc;

    public JdbcResendFacts(JdbcTemplate jdbc) { this.jdbc = Objects.requireNonNull(jdbc); }

    @Override public Optional<ResendFacts> lockAndRead(UUID clinicId, UUID intentId) {
        return jdbc.query("""
                SELECT i.id, i.clinic_id, i.appointment_request_id, i.status, i.amount_cents,
                       COALESCE(j.qr_expires_at, r.conservative_expires_at, i.expires_at) AS qr_expires_at,
                       (i.status='PAID' OR i.paid_at IS NOT NULL OR i.paid_amount_cents IS NOT NULL OR
                        EXISTS (SELECT 1 FROM payments.payment_transactions t WHERE t.intent_id=i.id AND t.clinic_id=i.clinic_id) OR
                        EXISTS (SELECT 1 FROM payments.pey_webhook_inbox w WHERE w.payment_intent_id=i.id AND w.clinic_id=i.clinic_id)) AS has_payment
                  FROM payments.payment_intents i
                  LEFT JOIN payments.payment_issuance_jobs j ON j.intent_id=i.id AND j.clinic_id=i.clinic_id
                  LEFT JOIN payments.payment_issuance_receipts r ON r.intent_id=i.id
                 WHERE i.id=? AND i.clinic_id=? FOR UPDATE OF i
                """, (rs, row) -> {
            Timestamp expiry = rs.getTimestamp("qr_expires_at");
            return new ResendFacts(rs.getObject("id", UUID.class), rs.getObject("clinic_id", UUID.class),
                    rs.getObject("appointment_request_id", UUID.class), rs.getString("status"),
                    rs.getLong("amount_cents"), expiry == null ? null : expiry.toInstant(), rs.getBoolean("has_payment"));
        }, intentId, clinicId).stream().findFirst();
    }
}
