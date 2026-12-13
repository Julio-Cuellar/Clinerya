package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.webhook.PendingWebhook;
import com.jclinical.payments.domain.webhook.WebhookDispatchPort;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Lado de B8 de {@code payments.pey_webhook_inbox}: toma filas {@code RECEIVED} de pago liquidado, las marca
 * {@code PROCESSED} con el vínculo al intent y cuenta los fallos. Todo corre en la transacción del llamador:
 * {@code FOR UPDATE SKIP LOCKED} mantiene la fila bloqueada hasta el commit (dos instancias nunca toman la misma)
 * y un rollback la deja {@code RECEIVED} sin cambios.
 *
 * <p>Solo se toman los tipos de evento de pago liquidado ({@code app.payments.pey.settled-event-types}); las demás
 * filas ({@code UNPARSEABLE}, {@code DUPLICATE}, otros tipos) no se tocan. Instantes en UTC; {@code last_error}
 * guarda solo un código (nunca el cuerpo ni mensajes con datos personales).
 */
public class JdbcWebhookDispatchInbox implements WebhookDispatchPort {

    private static final int MAX_ERROR_LENGTH = 500;

    private static final String CLAIM_PREFIX = """
            SELECT webhook_id, event_type, transaction_id, charge_id, intent_ref, paid_amount_cents, paid_at,
                   received_at, clinic_id
            FROM payments.pey_webhook_inbox
            WHERE status = 'RECEIVED' AND transaction_id IS NOT NULL AND event_type IN (""";

    private static final String MARK_PROCESSED = """
            UPDATE payments.pey_webhook_inbox
            SET status = 'PROCESSED', payment_intent_id = ?, processed_at = ?, last_error = NULL
            WHERE webhook_id = ? AND status = 'RECEIVED'
            """;

    private static final String RECORD_FAILURE = """
            UPDATE payments.pey_webhook_inbox
            SET attempts = attempts + 1,
                last_error = ?,
                status = CASE WHEN ? OR attempts + 1 >= ? THEN 'FAILED' ELSE status END
            WHERE webhook_id = ? AND status = 'RECEIVED'
            """;

    private final JdbcTemplate jdbc;
    private final List<String> settledEventTypes;

    public JdbcWebhookDispatchInbox(JdbcTemplate jdbc, Set<String> settledEventTypes) {
        if (settledEventTypes == null || settledEventTypes.isEmpty()) {
            throw new IllegalArgumentException("Se necesita al menos un tipo de evento de pago liquidado");
        }
        this.jdbc = jdbc;
        this.settledEventTypes = List.copyOf(settledEventTypes);
    }

    @Override
    public Optional<PendingWebhook> claimNext(Set<String> excludedWebhookIds) {
        List<Object> args = new ArrayList<>(settledEventTypes);
        StringBuilder sql = new StringBuilder(CLAIM_PREFIX).append(placeholders(settledEventTypes.size())).append(')');
        if (excludedWebhookIds != null && !excludedWebhookIds.isEmpty()) {
            sql.append(" AND webhook_id NOT IN (").append(placeholders(excludedWebhookIds.size())).append(')');
            args.addAll(excludedWebhookIds);
        }
        sql.append(" ORDER BY received_at, webhook_id FOR UPDATE SKIP LOCKED LIMIT 1");
        return jdbc.query(sql.toString(), (rs, rowNum) -> {
            Timestamp paidAt = rs.getTimestamp("paid_at");
            return new PendingWebhook(rs.getString("webhook_id"), rs.getString("event_type"),
                    rs.getString("transaction_id"), rs.getString("charge_id"),
                    rs.getObject("intent_ref", UUID.class), rs.getObject("paid_amount_cents", Long.class),
                    paidAt == null ? null : paidAt.toInstant(), rs.getTimestamp("received_at").toInstant(),
                    rs.getObject("clinic_id", UUID.class));
        }, args.toArray()).stream().findFirst();
    }

    @Override
    public void markProcessed(String webhookId, UUID intentId, Instant at) {
        if (jdbc.update(MARK_PROCESSED, intentId, Timestamp.from(at), webhookId) != 1) {
            throw new IllegalStateException("El webhook " + webhookId + " ya no estaba RECEIVED");
        }
    }

    @Override
    public void recordFailure(String webhookId, String code, boolean permanent, int maxAttempts) {
        String error = code == null ? null : code.substring(0, Math.min(code.length(), MAX_ERROR_LENGTH));
        jdbc.update(RECORD_FAILURE, error, permanent, maxAttempts, webhookId);
    }

    private static String placeholders(int count) {
        return String.join(", ", java.util.Collections.nCopies(count, "?"));
    }
}
