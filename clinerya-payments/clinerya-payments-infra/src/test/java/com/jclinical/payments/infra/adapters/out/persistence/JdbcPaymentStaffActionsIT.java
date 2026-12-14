package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.digital.PaymentStaffAction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.util.UUID;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;

/** Persistencia de acciones y bloqueo de hechos de reenvio contra PostgreSQL temporal. */
@EnabledIfEnvironmentVariable(named = "AUTOMATION_IT_JDBC_URL", matches = ".+")
class JdbcPaymentStaffActionsIT {
    private static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID OTHER = UUID.fromString("20000000-0000-0000-0000-000000000002");
    private static final UUID ACTOR = UUID.fromString("30000000-0000-0000-0000-000000000001");
    private static final Instant NOW = Instant.parse("2026-12-13T12:00:00Z");
    private JdbcTemplate jdbc;
    private JdbcPaymentStaffActions store;
    private JdbcResendFacts facts;

    @BeforeEach void setUp() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(System.getenv("AUTOMATION_IT_JDBC_URL"),
                System.getenv().getOrDefault("AUTOMATION_IT_JDBC_USER", "postgres"),
                System.getenv().getOrDefault("AUTOMATION_IT_JDBC_PASSWORD", "")));
        jdbc.update("DELETE FROM payments.payment_staff_actions");
        jdbc.update("DELETE FROM payments.payment_transactions");
        jdbc.update("DELETE FROM payments.pey_webhook_inbox");
        jdbc.update("DELETE FROM payments.payment_intents");
        seedIntent();
        store = new JdbcPaymentStaffActions(jdbc);
        facts = new JdbcResendFacts(jdbc);
    }

    @Test void insertsIdempotentlyByClinicAndMarksProcessedOnlyOnce() {
        var first = store.insertRequested(action("key-a", "a".repeat(64)));
        var duplicate = store.insertRequested(action("key-a", "a".repeat(64)));
        assertTrue(first.created());
        assertFalse(duplicate.created());
        assertEquals(first.action().id(), duplicate.action().id());
        assertEquals(Optional.of(first.action()), store.findByIdempotencyKey(CLINIC, "key-a"));
        assertTrue(store.findById(OTHER, first.action().id()).isEmpty());
        assertTrue(store.markProcessed(CLINIC, first.action().id(), PaymentStaffAction.Status.COMPLETED, "ENQUEUED", NOW));
        assertFalse(store.markProcessed(CLINIC, first.action().id(), PaymentStaffAction.Status.REJECTED, "LATE", NOW.plusSeconds(1)));
        assertFalse(store.markProcessed(OTHER, first.action().id(), PaymentStaffAction.Status.REJECTED, "OTHER", NOW));
        assertEquals(PaymentStaffAction.Status.COMPLETED, store.findById(CLINIC, first.action().id()).orElseThrow().status());
    }

    @Test void countsByIntentAndClinicAndReadsFactsOnlyForOwningClinic() {
        store.insertRequested(action("key-b", "b".repeat(64)));
        assertEquals(1, store.countByIntentSince(CLINIC, intentId(), PaymentStaffAction.Kind.RESEND_QR, NOW.minusSeconds(1)));
        assertEquals(1, store.countByClinicSince(CLINIC, PaymentStaffAction.Kind.RESEND_QR, NOW.minusSeconds(1)));
        assertEquals(NOW, store.lastRequestedAt(CLINIC, intentId(), PaymentStaffAction.Kind.RESEND_QR).orElseThrow());
        var read = facts.lockAndRead(CLINIC, intentId()).orElseThrow();
        assertEquals(CLINIC, read.clinicId());
        assertEquals(12550L, read.amountCents());
        assertEquals(NOW.plusSeconds(900), read.qrExpiresAt());
        assertFalse(read.hasPayment());
        assertTrue(facts.lockAndRead(OTHER, intentId()).isEmpty());
    }

    @Test void linkedPaymentPreventsResend() {
        jdbc.update("INSERT INTO payments.payment_transactions (transaction_id, intent_id, clinic_id, charge_id, amount_cents, currency, paid_at, transaction_class, source) " +
                "VALUES ('tx-a', ?, ?, 'charge-a', 12550, 'MXN', ?, 'PRIMARY', 'WEBHOOK')", intentId(), CLINIC, java.sql.Timestamp.from(NOW));
        assertTrue(facts.lockAndRead(CLINIC, intentId()).orElseThrow().hasPayment());
    }

    @Test void linkedWebhookPreventsResend() {
        jdbc.update("INSERT INTO payments.pey_webhook_inbox (webhook_id, webhook_timestamp, event_type, transaction_id, charge_id, " +
                        "paid_amount_cents, raw_body, status, clinic_id, payment_intent_id) " +
                        "VALUES ('webhook-linked', ?, 'codi.qr.payment_received', 'tx-linked', 'charge-a', 12550, '{}', 'PROCESSED', ?, ?)",
                java.sql.Timestamp.from(NOW), CLINIC, intentId());
        assertTrue(facts.lockAndRead(CLINIC, intentId()).orElseThrow().hasPayment());
    }

    @Test void activeReissueIndexBecomesDomainConflict() {
        store.insertRequested(reissue("reissue-a"));
        assertThrows(com.jclinical.payments.domain.digital.PaymentStaffActionStore.ActionInProgressException.class,
                () -> store.insertRequested(reissue("reissue-b")));
    }

    @Test void lockAndReadHoldsTheIntentRowUntilTransactionEnds() throws Exception {
        var tx = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            tx.executeWithoutResult(ignored -> {
                assertTrue(facts.lockAndRead(CLINIC, intentId()).isPresent());
                var update = pool.submit(() -> jdbc.update("UPDATE payments.payment_intents SET amount_cents=12551 WHERE id=?", intentId()));
                assertThrows(TimeoutException.class, () -> update.get(150, TimeUnit.MILLISECONDS));
            });
            assertEquals(1, pool.submit(() -> jdbc.update("UPDATE payments.payment_intents SET amount_cents=12552 WHERE id=?", intentId()))
                    .get(2, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }

    private PaymentStaffAction action(String key, String hash) {
        return new PaymentStaffAction(UUID.randomUUID(), CLINIC, intentId(), PaymentStaffAction.Kind.RESEND_QR,
                key, hash, ACTOR, "nota", 12550L, false, PaymentStaffAction.Status.REQUESTED, null, NOW, NOW);
    }

    private PaymentStaffAction reissue(String key) {
        return new PaymentStaffAction(UUID.randomUUID(), CLINIC, intentId(), PaymentStaffAction.Kind.REISSUE_QR,
                key, "c".repeat(64), ACTOR, null, null, false, PaymentStaffAction.Status.REQUESTED, null, NOW, NOW);
    }

    private static UUID intentId() { return UUID.fromString("10000000-0000-0000-0000-000000000001"); }

    private void seedIntent() {
        jdbc.update("INSERT INTO payments.payment_intents (id, clinic_id, doctor_staff_id, appointment_request_id, hold_id, patient_id, patient_hmac, " +
                "channel, status, amount_cents, attempt_number, max_reissues, pey_charge_id, qr_payload, expires_at, created_at, updated_at) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, 'QR', 'ISSUED', 12550, 1, 0, 'charge-a', 'never-read-here', ?, ?, ?)",
                intentId(), CLINIC, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "a".repeat(64),
                java.sql.Timestamp.from(NOW.plusSeconds(900)), java.sql.Timestamp.from(NOW), java.sql.Timestamp.from(NOW));
    }
}
