package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.core.payments.PaymentQr;
import com.jclinical.core.payments.PaymentQrPort;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Lector del QR de cobro sobre {@code payments.payment_intents.qr_payload} (A4b): la implementacion del contrato
 * {@link PaymentQrPort} de {@code clinerya-core} que Automation usa para entregar el cobro al paciente (regla 1.6:
 * Automation no toca la tabla).
 * <p>
 * Solo lectura, una sentencia, sin transaccion propia ni bloqueos; idempotente. Devuelve el QR unicamente si el intent
 * es de la clinica pedida, esta {@code ISSUED} (un intent pagado, vencido o cancelado ya no se debe mostrar) y guarda el
 * texto. {@code expires_at} es {@code TIMESTAMPTZ} y sale como instante UTC; el monto, en centavos. No registra el
 * texto del QR ni lo incluye en errores.
 */
public class JdbcPaymentQrReader implements PaymentQrPort {

    private static final String FIND = """
            SELECT id, attempt_number, qr_payload, qr_image, expires_at, amount_cents
              FROM payments.payment_intents
             WHERE id = ? AND clinic_id = ? AND status = 'ISSUED' AND qr_payload IS NOT NULL
            """;

    private final JdbcTemplate jdbc;

    public JdbcPaymentQrReader(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public Optional<PaymentQr> findQr(UUID clinicId, UUID intentId) {
        Objects.requireNonNull(clinicId, "clinicId");
        Objects.requireNonNull(intentId, "intentId");
        return jdbc.query(FIND, (rs, row) -> {
            Timestamp expires = rs.getTimestamp("expires_at");
            return new PaymentQr(rs.getObject("id", UUID.class), rs.getInt("attempt_number"), rs.getString("qr_payload"),
                    expires == null ? null : expires.toInstant(), rs.getLong("amount_cents"), rs.getBytes("qr_image"));
        }, intentId, clinicId).stream().findFirst();
    }
}
