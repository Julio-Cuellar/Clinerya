package com.jclinical.automation.infra.adapters.out.crossmodule;

import com.jclinical.core.payments.PaymentMessageLog;
import com.jclinical.core.payments.PaymentMessageLogPort;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Lectura aislada y sin datos personales de la entrega de mensajes de pago. */
public class PaymentMessageLogAdapter implements PaymentMessageLogPort {

    private static final String SQL = """
            SELECT id, payment_message_kind, status, last_error, delivery_status, via_template, attempts,
                   created_at, sent_at
              FROM automation.outbound_messages
             WHERE clinic_id = ? AND payment_intent_id = ?
             ORDER BY created_at, id
            """;

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public PaymentMessageLogAdapter(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public List<PaymentMessageLog> findByIntent(UUID clinicId, UUID intentId) {
        return jdbc.query(SQL, (row, index) -> new PaymentMessageLog(
                row.getObject("id", UUID.class), kind(row.getString("payment_message_kind")), row.getString("status"),
                failureCode(row.getString("payment_message_kind"), row.getString("status"), row.getString("last_error"),
                        row.getString("delivery_status")),
                row.getBoolean("via_template"), row.getInt("attempts"), instant(row.getTimestamp("created_at")),
                instant(row.getTimestamp("sent_at"))), clinicId, intentId);
    }

    private Instant instant(Timestamp timestamp) {
        if (timestamp == null) return null;
        LocalDateTime local = timestamp.toLocalDateTime();
        return local.atZone(clock.getZone()).toInstant();
    }

    private static String kind(String kind) {
        return kind == null ? "UNKNOWN" : kind;
    }

    private static String failureCode(String kind, String status, String lastError, String deliveryStatus) {
        String normalizedError = normalize(lastError);
        String normalizedStatus = normalize(deliveryStatus);
        if (has(normalizedError, "plantilla", "template") || has(normalizedStatus, "TEMPLATE_MISSING")) return "TEMPLATE_MISSING";
        if (has(normalizedError, "progreso", "progress") && has(normalizedError, "venc", "expired", "vigente"))
            return "PROGRESS".equals(kind) ? "PROGRESS_EXPIRED" : "QR_EXPIRING";
        if (has(normalizedError, "qr", "cobro") && has(normalizedError, "expir", "vigencia", "margen"))
            return "QR_EXPIRING";
        if (!normalizedError.isBlank() || "FAILED".equals(status) || normalizedStatus.contains("fail")) return "CHANNEL_ERROR";
        return null;
    }

    private static boolean has(String value, String... tokens) {
        for (String token : tokens) if (value.contains(token)) return true;
        return false;
    }

    private static String normalize(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }
}
