package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.webhook.InboxEntry;
import com.jclinical.payments.domain.webhook.InboxResult;
import com.jclinical.payments.domain.webhook.PeyWebhookInboxPort;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.util.List;

/**
 * Bandeja {@code payments.pey_webhook_inbox} (M3). La idempotencia la deciden los índices únicos de
 * la base, no una lectura previa, para que dos entregas simultáneas no se cuelen:
 * <ol>
 *   <li>INSERT como RECEIVED (o UNPARSEABLE) con ON CONFLICT DO NOTHING. Si entra, es nuevo.</li>
 *   <li>Si no entró y el webhook-id ya existe, es un reintento de Pey (REPLAY).</li>
 *   <li>Si no, chocó con otra notificación de la misma transacción y tipo: se guarda como
 *       DUPLICATE apuntando a la original, para que B14 abra el caso.</li>
 * </ol>
 */
public class JdbcPeyWebhookInbox implements PeyWebhookInboxPort {

    private static final String INSERT = """
            INSERT INTO payments.pey_webhook_inbox
                (webhook_id, webhook_timestamp, event_type, transaction_id, charge_id, paid_amount_cents,
                 raw_body, status, duplicate_of, received_at, intent_ref, paid_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT DO NOTHING
            """;

    private final JdbcTemplate jdbc;

    public JdbcPeyWebhookInbox(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public InboxResult store(InboxEntry entry) {
        String status = entry.parsed() ? "RECEIVED" : "UNPARSEABLE";
        if (insert(entry, status, null) == 1) {
            return InboxResult.NEW;
        }
        if (exists(entry.webhookId())) {
            return InboxResult.REPLAY;
        }
        List<String> original = jdbc.queryForList("""
                SELECT webhook_id FROM payments.pey_webhook_inbox
                WHERE transaction_id = ? AND event_type = ? AND status <> 'DUPLICATE'
                """, String.class, entry.transactionId(), entry.eventType());
        String duplicateOf = original.isEmpty() ? null : original.get(0);
        // Solo choca por webhook-id si otra entrega idéntica ganó la carrera: también es REPLAY.
        return insert(entry, "DUPLICATE", duplicateOf) == 1 ? InboxResult.DUPLICATE_TRANSACTION : InboxResult.REPLAY;
    }

    private int insert(InboxEntry entry, String status, String duplicateOf) {
        return jdbc.update(INSERT,
                entry.webhookId(),
                Timestamp.from(entry.webhookTimestamp()),
                entry.eventType(),
                entry.transactionId(),
                entry.chargeId(),
                entry.paidAmountCents(),
                entry.rawBody(),
                status,
                duplicateOf,
                Timestamp.from(entry.receivedAt()),
                entry.intentRef(),
                entry.paidAt() == null ? null : Timestamp.from(entry.paidAt()));
    }

    private boolean exists(String webhookId) {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM payments.pey_webhook_inbox WHERE webhook_id = ?", Integer.class, webhookId);
        return count != null && count > 0;
    }
}
