package com.jclinical.billing.infra.adapters.out.persistence;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Lectura y marcado de la bandeja de salida ({@code billing.event_outbox}). Toma los eventos vencidos con
 * {@code FOR UPDATE SKIP LOCKED}, de modo que dos instancias no publican el mismo evento.
 */
public class JdbcBillingOutboxStore implements BillingOutboxStore {

    private static final int MAX_ERROR_LENGTH = 500;

    private final JdbcTemplate jdbc;

    public JdbcBillingOutboxStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<BillingOutboxRow> claimDue(int limit, Instant now) {
        return jdbc.query(
                "SELECT id, routing_key, payload::text AS payload, attempts FROM billing.event_outbox "
                        + "WHERE published_at IS NULL AND dead_at IS NULL AND next_attempt_at <= ? "
                        + "ORDER BY created_at, id LIMIT ? FOR UPDATE SKIP LOCKED",
                (rs, rowNum) -> new BillingOutboxRow(
                        rs.getObject("id", UUID.class), rs.getString("routing_key"),
                        rs.getString("payload"), rs.getInt("attempts")),
                Timestamp.from(now), limit);
    }

    @Override
    public void markPublished(UUID id, Instant at) {
        jdbc.update("UPDATE billing.event_outbox SET published_at = ?, last_error = NULL WHERE id = ?",
                Timestamp.from(at), id);
    }

    @Override
    public void markFailed(UUID id, String error, Instant nextAttemptAt) {
        jdbc.update("UPDATE billing.event_outbox SET attempts = attempts + 1, last_error = ?, next_attempt_at = ? "
                + "WHERE id = ?", truncate(error), Timestamp.from(nextAttemptAt), id);
    }

    @Override
    public void markDead(UUID id, String error) {
        jdbc.update("UPDATE billing.event_outbox SET dead_at = now(), last_error = ? WHERE id = ?",
                truncate(error), id);
    }

    @Override
    public int purgePublishedBefore(Instant cutoff) {
        return jdbc.update("DELETE FROM billing.event_outbox WHERE published_at IS NOT NULL AND published_at < ?",
                Timestamp.from(cutoff));
    }

    private static String truncate(String error) {
        if (error == null) {
            return null;
        }
        return error.length() <= MAX_ERROR_LENGTH ? error : error.substring(0, MAX_ERROR_LENGTH);
    }
}
