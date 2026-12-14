package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.issuance.IssuanceIntent;
import com.jclinical.payments.domain.issuance.IssuanceKind;
import com.jclinical.payments.domain.issuance.async.InsertJobResult;
import com.jclinical.payments.domain.issuance.async.IssuanceJob;
import com.jclinical.payments.domain.issuance.async.IssuanceReceipt;
import com.jclinical.payments.domain.issuance.async.IssuanceReceiptStore.SaveResult;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.pey.PeyChargeMode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** H3-A contra PostgreSQL real: usar exclusivamente una base temporal via PAYMENTS_IT_JDBC_*. */
@EnabledIfEnvironmentVariable(named = "PAYMENTS_IT_JDBC_URL", matches = ".+")
class JdbcAsyncIssuanceStoresIT {
    private static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID DOCTOR = UUID.fromString("70000000-0000-0000-0000-000000000001");
    private static final UUID PATIENT = UUID.fromString("80000000-0000-0000-0000-000000000001");
    private static final String HMAC = "a".repeat(64);
    private final Instant now = Instant.parse("2026-12-14T15:00:00Z");
    private JdbcTemplate jdbc;
    private JdbcIssuanceStore intents;
    private JdbcIssuanceJobStore jobs;
    private JdbcIssuanceReceiptStore receipts;

    @BeforeEach void setUp() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(System.getenv("PAYMENTS_IT_JDBC_URL"),
                System.getenv().getOrDefault("PAYMENTS_IT_JDBC_USER", "postgres"),
                System.getenv().getOrDefault("PAYMENTS_IT_JDBC_PASSWORD", "")));
        jdbc.update("DELETE FROM payments.payment_issuance_receipts");
        jdbc.update("DELETE FROM payments.payment_issuance_jobs");
        jdbc.update("DELETE FROM payments.fraud_reviews");
        jdbc.update("DELETE FROM payments.payment_transactions");
        jdbc.update("DELETE FROM payments.payment_intents");
        jdbc.update("DELETE FROM payments.consumed_commands");
        intents = new JdbcIssuanceStore(jdbc);
        jobs = new JdbcIssuanceJobStore(jdbc);
        receipts = new JdbcIssuanceReceiptStore(jdbc);
    }

    @Test void reservesQueueCapacityAndDeduplicatesByIntent() {
        IssuanceJob first = seed(UUID.randomUUID(), CLINIC);
        IssuanceJob second = seed(UUID.randomUUID(), CLINIC);
        assertEquals(InsertJobResult.CREATED, jobs.insertIfCapacity(first, 4, 1));
        assertEquals(InsertJobResult.ALREADY_EXISTS, jobs.insertIfCapacity(first, 4, 1));
        assertEquals(InsertJobResult.CLINIC_CAPACITY_FULL, jobs.insertIfCapacity(second, 4, 1));
        assertEquals(first, jobs.find(first.intentId()).orElseThrow());
    }

    @Test void leasesFenceHeartbeatAndPreBarrierRecovery() {
        IssuanceJob job = seed(UUID.randomUUID(), CLINIC);
        assertEquals(InsertJobResult.CREATED, jobs.insertIfCapacity(job, 4, 10));
        var leased = jobs.claimNext("worker-a", now, Duration.ofSeconds(30), 4, 1).orElseThrow();
        assertEquals(1, leased.leaseGeneration());
        assertTrue(jobs.heartbeat(job.intentId(), "worker-a", 1, now.plusSeconds(60)));
        assertFalse(jobs.heartbeat(job.intentId(), "worker-b", 1, now.plusSeconds(60)));
        assertEquals(1, jobs.recoverExpiredLeases(now.plusSeconds(61)));
        // Recovery advances the fencing token; taking ownership advances it again.
        assertEquals(3, jobs.claimNext("worker-b", now.plusSeconds(61), Duration.ofSeconds(30), 4, 1)
                .orElseThrow().leaseGeneration());
    }

    @Test void closesOnlyReadyJobsWhoseAcceptanceDeadlinePassed() {
        IssuanceJob ready = seed(UUID.randomUUID(), CLINIC);
        IssuanceJob leased = seed(UUID.randomUUID(), UUID.fromString("20000000-0000-0000-0000-000000000002"));
        jobs.insertIfCapacity(ready, 4, 10);
        jobs.insertIfCapacity(leased, 4, 10);
        assertEquals(java.util.List.of(), jobs.findExpiredBeforeStart(now.plusSeconds(479), 10));
        assertFalse(jobs.closeExpiredBeforeStart(ready.intentId(), now.plusSeconds(479)), "antes del plazo no cierra");
        Instant late = now.plusSeconds(481);
        var taken = jobs.claimNext("worker-a", late.minusSeconds(1), Duration.ofSeconds(60), 4, 1).orElseThrow();
        UUID takenId = taken.job().intentId();
        UUID other = takenId.equals(ready.intentId()) ? leased.intentId() : ready.intentId();
        assertFalse(jobs.closeExpiredBeforeStart(takenId, late), "un trabajo con lease no se cierra");
        assertEquals(java.util.List.of(other), jobs.findExpiredBeforeStart(late, 10));
        assertTrue(jobs.closeExpiredBeforeStart(other, late));
        assertFalse(jobs.closeExpiredBeforeStart(other, late), "segundo cierre: ya no es READY");
        assertEquals("DONE", jdbc.queryForObject("SELECT state FROM payments.payment_issuance_jobs WHERE intent_id=?",
                String.class, other));
    }

    @Test void receiptIsImmutableAndSameHashIsIdempotent() {
        IssuanceJob job = seed(UUID.randomUUID(), CLINIC);
        jobs.insertIfCapacity(job, 4, 10);
        IssuanceReceipt receipt = new IssuanceReceipt(job.intentId(), "IDC-test", "qr_test", null,
                now.plusSeconds(3600), now, "a".repeat(64));
        assertEquals(SaveResult.SAVED, receipts.save(receipt));
        assertEquals(SaveResult.DUPLICATE, receipts.save(receipt));
        assertEquals(SaveResult.CONFLICT, receipts.save(new IssuanceReceipt(job.intentId(), "IDC-other", "qr_other",
                null, now.plusSeconds(3600), now, "b".repeat(64))));
        assertEquals(receipt, receipts.find(job.intentId()).orElseThrow());
    }

    @Test void deletingIntentCascadesItsAuxiliaryJobAndReceiptRows() {
        IssuanceJob job = seed(UUID.randomUUID(), CLINIC);
        jobs.insertIfCapacity(job, 4, 10);
        receipts.save(new IssuanceReceipt(job.intentId(), "IDC-test", "qr_test", null,
                now.plusSeconds(3600), now, "a".repeat(64)));

        jdbc.update("DELETE FROM payments.payment_intents WHERE id = ?", job.intentId());

        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM payments.payment_issuance_jobs WHERE intent_id = ?",
                Integer.class, job.intentId()));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM payments.payment_issuance_receipts WHERE intent_id = ?",
                Integer.class, job.intentId()));
    }

    private IssuanceJob seed(UUID id, UUID clinic) {
        UUID request = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        IssuanceIntent intent = new IssuanceIntent(id, clinic, DOCTOR, request, UUID.randomUUID(), 1, 15_000,
                PeyChargeMode.QR, 2, HMAC, "h3a-test", PaymentIntentStatus.QUEUED);
        assertEquals(com.jclinical.payments.domain.issuance.CreateOutcome.CREATED,
                intents.createIntent(intent, PATIENT, event));
        return new IssuanceJob(id, IssuanceKind.REQUEST_RESOLVED, event, clinic, request, intent.holdId(), DOCTOR,
                1, 15_000, now.plusSeconds(600), now.plusSeconds(480), "QR", 2, HMAC, "h3a-test", now);
    }
}
