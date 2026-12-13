package com.jclinical.payments.infra.adapters.out.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.payments.domain.ledger.InboxTransaction;
import com.jclinical.payments.domain.ledger.InboxTransactionSource;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.DateTimeException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Transacciones de {@code payments.pey_webhook_inbox} (M3) que aún no están en el ledger. Solo
 * filas que no son {@code DUPLICATE} (F-09) y de los tipos de evento de pago liquidado configurados.
 * El intent se encuentra por {@code charge_id}. Si la fila trae clínica, el intent debe pertenecerle.
 * {@code paidAt} y la moneda no son columnas de la
 * bandeja: se leen del cuerpo crudo en rutas <b>provisionales</b> (como
 * {@code JacksonPeyWebhookPayloadReader}; Pey aún no tiene documentación) y, si no están o no son
 * válidas, quedan en {@code null}: nunca se inventan.
 */
public class JdbcInboxTransactionSource implements InboxTransactionSource {

    static final String PAID_AT = "/datePaid";
    /** Pey solo cobra CoDi y documenta todos sus montos en MXN; el webhook no trae moneda. */
    static final String CODI_EVENT_PREFIX = "codi.";
    static final String CODI_CURRENCY = "MXN";

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final Set<String> settledEventTypes;

    public JdbcInboxTransactionSource(JdbcTemplate jdbc, ObjectMapper objectMapper, Set<String> settledEventTypes) {
        if (settledEventTypes == null || settledEventTypes.isEmpty()) {
            throw new IllegalArgumentException("Se necesita al menos un tipo de evento de pago liquidado");
        }
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.settledEventTypes = Set.copyOf(settledEventTypes);
    }

    @Override
    public List<InboxTransaction> pending(int maxRows) {
        List<String> types = List.copyOf(settledEventTypes);
        String placeholders = String.join(", ", types.stream().map(t -> "?").toList());
        String sql = """
                SELECT b.webhook_id, b.status, b.event_type, b.transaction_id, i.id AS intent_id, b.charge_id,
                       b.paid_amount_cents, b.raw_body
                FROM payments.pey_webhook_inbox b
                LEFT JOIN payments.payment_intents i ON i.pey_charge_id = b.charge_id
                WHERE b.transaction_id IS NOT NULL
                  AND (b.clinic_id IS NULL OR i.id IS NULL OR b.clinic_id = i.clinic_id)
                  AND b.status <> 'DUPLICATE'
                  AND b.status <> 'UNPARSEABLE'
                  AND b.event_type IN (""" + placeholders + """
                )
                  AND NOT EXISTS (SELECT 1 FROM payments.payment_transactions t
                                  WHERE t.transaction_id = b.transaction_id)
                ORDER BY b.received_at, b.webhook_id
                LIMIT ?
                """;
        List<Object> args = new ArrayList<>(types);
        args.add(maxRows);
        return jdbc.query(sql, (rs, rowNum) -> map(rs), args.toArray());
    }

    InboxTransaction map(ResultSet rs) throws SQLException {
        JsonNode body = parse(rs.getString("raw_body"));
        return new InboxTransaction(
                rs.getString("webhook_id"),
                rs.getString("status"),
                rs.getString("transaction_id"),
                rs.getObject("intent_id", UUID.class),
                rs.getString("charge_id"),
                rs.getObject("paid_amount_cents", Long.class),
                currency(rs.getString("event_type")),
                paidAt(body));
    }

    private JsonNode parse(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            return objectMapper.readTree(raw);
        } catch (JsonProcessingException ex) {
            return null;
        }
    }

    private static Instant paidAt(JsonNode body) {
        if (body == null || !body.at(PAID_AT).isIntegralNumber() || !body.at(PAID_AT).canConvertToLong()) {
            return null;
        }
        long seconds = body.at(PAID_AT).asLong();
        if (seconds <= 0) {
            return null;
        }
        try {
            return Instant.ofEpochSecond(seconds);
        } catch (DateTimeException ex) {
            return null;
        }
    }

    private static String currency(String eventType) {
        return eventType != null && eventType.startsWith(CODI_EVENT_PREFIX) ? CODI_CURRENCY : null;
    }
}
