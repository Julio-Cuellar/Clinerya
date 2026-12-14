package com.jclinical.messaging.outbox;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

/**
 * Outbox en PostgreSQL. {@link #claimBatch} bloquea las filas con SKIP LOCKED, asi que debe
 * llamarse dentro de una transaccion: dos instancias de la aplicacion nunca entregan el mismo
 * evento a la vez.
 */
@RequiredArgsConstructor
public class JdbcOutboxStore implements OutboxStore {

    private static final String INSERT_SQL = """
            INSERT INTO messaging.outbox_events (id, routing_key, payload_type, payload, created_at)
            VALUES (?, ?, ?, ?, ?)
            """;

    private static final String CLAIM_SQL = """
            SELECT id, routing_key, payload_type, payload, created_at, attempts
              FROM messaging.outbox_events
             WHERE dead_at IS NULL
               AND (last_error IS NULL OR last_error NOT LIKE 'retry-at=%'
                    OR substring(last_error from '^retry-at=([^|]+)')::timestamp <= (CURRENT_TIMESTAMP AT TIME ZONE 'UTC'))
               AND NOT EXISTS (
                    SELECT 1 FROM messaging.outbox_events earlier
                     WHERE earlier.dead_at IS NULL
                       AND earlier.seq < outbox_events.seq
                       AND earlier.last_error LIKE 'retry-at=%'
                       AND substring(earlier.last_error from '^retry-at=([^|]+)')::timestamp > (CURRENT_TIMESTAMP AT TIME ZONE 'UTC')
               )
             ORDER BY seq
             FOR UPDATE SKIP LOCKED
             LIMIT ?
            """;

    private final JdbcTemplate jdbcTemplate;

    @Override
    public void append(OutboxEvent event) {
        jdbcTemplate.update(INSERT_SQL, event.id(), event.routingKey(), event.payloadType(), event.payload(),
                Timestamp.valueOf(event.createdAt()));
    }

    @Override
    public List<OutboxEvent> claimBatch(int limit) {
        return jdbcTemplate.query(CLAIM_SQL, (row, rowNum) -> new OutboxEvent(
                row.getObject("id", UUID.class),
                row.getString("routing_key"),
                row.getString("payload_type"),
                row.getString("payload"),
                row.getTimestamp("created_at").toLocalDateTime(),
                row.getInt("attempts")), limit);
    }

    @Override
    public void markPublished(UUID eventId) {
        jdbcTemplate.update("DELETE FROM messaging.outbox_events WHERE id = ?", eventId);
    }

    @Override
    public void markFailed(UUID eventId, String error) {
        jdbcTemplate.update("UPDATE messaging.outbox_events SET attempts = attempts + 1, last_error = ? WHERE id = ?",
                error, eventId);
    }

    @Override
    public void markFailed(UUID eventId, String error, LocalDateTime retryAt) {
        jdbcTemplate.update("UPDATE messaging.outbox_events SET attempts = attempts + 1, last_error = ? WHERE id = ?",
                retryMarker(retryAt, error), eventId);
    }

    @Override
    public void markDead(UUID eventId, String error) {
        jdbcTemplate.update(
                "UPDATE messaging.outbox_events SET dead_at = CURRENT_TIMESTAMP, last_error = ? WHERE id = ?",
                error, eventId);
    }

    @Override
    public boolean replayDead(UUID eventId, LocalDateTime retryAt) {
        return jdbcTemplate.update("""
                UPDATE messaging.outbox_events
                   SET attempts = 0, dead_at = NULL, last_error = ?
                 WHERE id = ? AND dead_at IS NOT NULL
                """, new Object[]{retryMarker(retryAt, "replay"), eventId}) == 1;
    }

    @Override
    public int replayDeadBatch(int limit, LocalDateTime retryAt) {
        if (limit < 1) {
            return 0;
        }
        return jdbcTemplate.update("""
                WITH selected AS (
                    SELECT id FROM messaging.outbox_events
                     WHERE dead_at IS NOT NULL
                     ORDER BY seq
                     FOR UPDATE SKIP LOCKED
                     LIMIT ?
                )
                UPDATE messaging.outbox_events event
                   SET attempts = 0, dead_at = NULL, last_error = ?
                  FROM selected
                 WHERE event.id = selected.id
                """, limit, retryMarker(retryAt, "replay"));
    }

    private static String retryMarker(LocalDateTime retryAt, String reason) {
        return "retry-at=" + retryAt.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME) + "|" + reason;
    }
}
