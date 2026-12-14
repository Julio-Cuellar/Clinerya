package com.jclinical.messaging.outbox;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** PostgreSQL real del esquema de prueba creado con las migraciones del repositorio. */
class JdbcOutboxStoreIT {

    private JdbcTemplate jdbc;
    private JdbcOutboxStore store;

    @BeforeEach
    void connectAndClear() {
        String url = requiredEnv("MESSAGING_IT_JDBC_URL");
        String user = requiredEnv("MESSAGING_IT_JDBC_USER");
        String password = requiredEnv("MESSAGING_IT_JDBC_PASSWORD");
        DriverManagerDataSource dataSource = new DriverManagerDataSource(url, user, password);
        jdbc = new JdbcTemplate(dataSource);
        store = new JdbcOutboxStore(jdbc);
        jdbc.update("DELETE FROM messaging.outbox_events");
    }

    @Test
    void criticalRetryWaitsAndDeadReplayRestoresOnePendingRow() {
        UUID id = UUID.randomUUID();
        LocalDateTime now = LocalDateTime.now(java.time.Clock.systemUTC());
        store.append(new OutboxEvent(id, "payment.codi.queued", "x.Event", "{}", now));
        LocalDateTime retryAt = now.plusMinutes(3);

        store.markFailed(id, "NO_ROUTE", retryAt);

        assertTrue(store.claimBatch(10).isEmpty(), "no reclama durante el backoff registrado en last_error");
        jdbc.update("UPDATE messaging.outbox_events SET dead_at = CURRENT_TIMESTAMP WHERE id = ?", id);
        assertTrue(store.replayDead(id, retryAt));
        assertFalse(store.replayDead(id, retryAt), "el replay por id es idempotente");
        assertEquals(0, jdbc.queryForObject("SELECT attempts FROM messaging.outbox_events WHERE id = ?",
                Integer.class, id));
        assertTrue(store.claimBatch(10).isEmpty(), "el replay también respeta el backoff");

        jdbc.update("UPDATE messaging.outbox_events SET last_error = NULL WHERE id = ?", id);
        assertEquals(1, store.claimBatch(10).size());
    }

    @Test
    void replayBatchOnlyResetsTheRequestedNumberOfDeadRows() {
        LocalDateTime now = LocalDateTime.now(java.time.Clock.systemUTC());
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        store.append(new OutboxEvent(first, "payment.codi.issued", "x.Event", "{}", now));
        store.append(new OutboxEvent(second, "payment.retry.requested", "x.Event", "{}", now));
        jdbc.update("UPDATE messaging.outbox_events SET dead_at = CURRENT_TIMESTAMP, attempts = 5");

        assertEquals(1, store.replayDeadBatch(1, now.plusMinutes(1)));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM messaging.outbox_events WHERE dead_at IS NULL",
                Integer.class));
        assertEquals(1, store.replayDeadBatch(5, now.plusMinutes(1)));
    }

    private static String requiredEnv(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " debe apuntar a una base temporal de pruebas");
        }
        return value;
    }
}
