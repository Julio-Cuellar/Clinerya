package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.webhook.InboxEntry;
import com.jclinical.payments.domain.webhook.InboxResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Prueba contra PostgreSQL real con M3 aplicada. Opcional: solo corre si se define
 * {@code PAYMENTS_IT_JDBC_URL} (y, si hace falta, {@code PAYMENTS_IT_JDBC_USER} y
 * {@code PAYMENTS_IT_JDBC_PASSWORD}). Usar una base desechable: borra la bandeja.
 */
@EnabledIfEnvironmentVariable(named = "PAYMENTS_IT_JDBC_URL", matches = ".+")
class JdbcPeyWebhookInboxIT {

    private JdbcTemplate jdbc;
    private JdbcPeyWebhookInbox inbox;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                System.getenv("PAYMENTS_IT_JDBC_URL"),
                System.getenv().getOrDefault("PAYMENTS_IT_JDBC_USER", "postgres"),
                System.getenv().getOrDefault("PAYMENTS_IT_JDBC_PASSWORD", ""));
        jdbc = new JdbcTemplate(dataSource);
        jdbc.update("DELETE FROM payments.pey_webhook_inbox");
        inbox = new JdbcPeyWebhookInbox(jdbc);
    }

    private static InboxEntry entry(String webhookId, String transactionId, boolean parsed) {
        Instant now = Instant.parse("2026-12-09T15:29:05Z");
        return new InboxEntry(webhookId, now, parsed ? "payment.completed" : null, parsed ? transactionId : null,
                "chg_1", 15000L, "{\"raw\":\"" + webhookId + "\"}", parsed, now);
    }

    @Test
    void savesAndClaimsTheClinicWhileHistoricalRowsStillReadAsNull() {
        UUID clinicId = UUID.fromString("20000000-0000-0000-0000-000000000001");
        jdbc.update("""
                INSERT INTO payments.pey_webhook_inbox
                    (webhook_id, webhook_timestamp, event_type, transaction_id, raw_body, status)
                VALUES ('msg_old', '2026-12-09T15:00:00Z', 'payment.completed', 'tx_old', '{}', 'RECEIVED')
                """);
        Instant now = Instant.parse("2026-12-09T15:29:05Z");
        assertEquals(InboxResult.NEW, inbox.store(new InboxEntry("msg_new", now, "payment.completed",
                "tx_new", "chg_1", 15_000L, "{}", true, now, null, null, clinicId)));

        JdbcWebhookDispatchInbox dispatch = new JdbcWebhookDispatchInbox(jdbc, Set.of("payment.completed"));
        assertEquals(clinicId, jdbc.queryForObject(
                "SELECT clinic_id FROM payments.pey_webhook_inbox WHERE webhook_id = 'msg_new'", UUID.class));
        assertEquals(clinicId, dispatch.claimNext(Set.of("msg_old")).orElseThrow().clinicId());
        assertNull(dispatch.claimNext(Set.of("msg_new")).orElseThrow().clinicId());
    }

    @Test
    void newThenReplayThenDuplicateTransaction() {
        assertEquals(InboxResult.NEW, inbox.store(entry("msg_1", "tx_1", true)));
        assertEquals(InboxResult.REPLAY, inbox.store(entry("msg_1", "tx_1", true)));
        assertEquals(InboxResult.DUPLICATE_TRANSACTION, inbox.store(entry("msg_2", "tx_1", true)));
        assertEquals(InboxResult.REPLAY, inbox.store(entry("msg_2", "tx_1", true)));

        assertEquals("RECEIVED", status("msg_1"));
        assertEquals("DUPLICATE", status("msg_2"));
        assertEquals("msg_1", jdbc.queryForObject(
                "SELECT duplicate_of FROM payments.pey_webhook_inbox WHERE webhook_id = 'msg_2'", String.class));
        assertEquals("{\"raw\":\"msg_1\"}", jdbc.queryForObject(
                "SELECT raw_body FROM payments.pey_webhook_inbox WHERE webhook_id = 'msg_1'", String.class));
    }

    @Test
    void unparseableBodiesAreKeptOncePerWebhookId() {
        assertEquals(InboxResult.NEW, inbox.store(entry("msg_a", null, false)));
        assertEquals(InboxResult.NEW, inbox.store(entry("msg_b", null, false)));
        assertEquals(InboxResult.REPLAY, inbox.store(entry("msg_a", null, false)));
        assertEquals("UNPARSEABLE", status("msg_a"));
    }

    @Test
    void concurrentDeliveriesOfTheSameTransactionLeaveExactlyOneReceived() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Callable<InboxResult>> calls = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                String id = "msg_c" + i;
                calls.add(() -> inbox.store(entry(id, "tx_c", true)));
            }
            List<InboxResult> results = new ArrayList<>();
            for (Future<InboxResult> future : pool.invokeAll(calls)) {
                results.add(future.get());
            }
            assertEquals(1, results.stream().filter(r -> r == InboxResult.NEW).count());
            assertEquals(7, results.stream().filter(r -> r == InboxResult.DUPLICATE_TRANSACTION).count());
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM payments.pey_webhook_inbox WHERE transaction_id = 'tx_c' AND status = 'RECEIVED'",
                Integer.class));
        assertTrue(jdbc.queryForObject(
                "SELECT bool_and(duplicate_of IS NOT NULL) FROM payments.pey_webhook_inbox WHERE status = 'DUPLICATE'",
                Boolean.class));
    }

    private String status(String webhookId) {
        return jdbc.queryForObject(
                "SELECT status FROM payments.pey_webhook_inbox WHERE webhook_id = ?", String.class, webhookId);
    }
}
