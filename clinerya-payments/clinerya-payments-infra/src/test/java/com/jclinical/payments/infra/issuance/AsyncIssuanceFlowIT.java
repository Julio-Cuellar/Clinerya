package com.jclinical.payments.infra.issuance;

import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.payments.domain.account.ClinicPeyAccount;
import com.jclinical.payments.domain.account.ClinicPeyAccountPort;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.Decision;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.PreQrResponse;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.issuance.*;
import com.jclinical.payments.domain.issuance.async.*;
import com.jclinical.payments.domain.pey.*;
import com.jclinical.payments.domain.policy.DepositLimits;
import com.jclinical.payments.domain.policy.DepositPolicy;
import com.jclinical.payments.domain.policy.DepositPolicyPort;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcIssuanceJobStore;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcIssuanceReceiptStore;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcIssuanceStore;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcPreQrSignals;
import com.jclinical.payments.infra.config.TransactionTemplateAtomic;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.net.InetSocketAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Integración H3 de aceptación, stores JDBC y worker contra PostgreSQL temporal; Pey siempre es local/doble. */
@EnabledIfEnvironmentVariable(named = "PAYMENTS_IT_JDBC_URL", matches = ".+")
class AsyncIssuanceFlowIT {
    private static final Instant NOW = Instant.parse("2026-12-14T16:00:00Z");
    private static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID REQUEST = UUID.fromString("30000000-0000-0000-0000-000000000001");
    private static final UUID HOLD = UUID.fromString("60000000-0000-0000-0000-000000000001");
    private static final UUID DOCTOR = UUID.fromString("70000000-0000-0000-0000-000000000001");
    private static final UUID PATIENT = UUID.fromString("80000000-0000-0000-0000-000000000001");
    private static final long DEPOSIT = 15_000L;
    private HikariDataSource dataSource;
    private JdbcTemplate jdbc;
    private JdbcIssuanceStore intents;
    private JdbcIssuanceJobStore jobs;
    private JdbcIssuanceReceiptStore receipts;
    private IssuanceAcceptanceService acceptance;
    private IssuanceWorker worker;
    private MutableClock clock;
    private final AtomicInteger peyCalls = new AtomicInteger();
    private final AtomicBoolean transactionDuringPey = new AtomicBoolean();
    private final AtomicInteger activeConnectionsDuringPey = new AtomicInteger(-1);
    private volatile CountDownLatch peyEntered;
    private volatile CountDownLatch peyRelease;

    @BeforeEach void setUp() {
        HikariConfig hikari = new HikariConfig();
        hikari.setJdbcUrl(System.getenv("PAYMENTS_IT_JDBC_URL"));
        hikari.setUsername(System.getenv().getOrDefault("PAYMENTS_IT_JDBC_USER", "postgres"));
        hikari.setPassword(System.getenv().getOrDefault("PAYMENTS_IT_JDBC_PASSWORD", ""));
        hikari.setMaximumPoolSize(2);
        hikari.setPoolName("h3e-it");
        dataSource = new HikariDataSource(hikari);
        jdbc = new JdbcTemplate(dataSource);
        clock = new MutableClock(NOW);
        jdbc.update("CREATE TABLE IF NOT EXISTS public.it_events (id serial PRIMARY KEY, routing_key text NOT NULL, event_id text NOT NULL)");
        jdbc.update("DELETE FROM public.it_events");
        jdbc.update("DELETE FROM payments.payment_issuance_receipts");
        jdbc.update("DELETE FROM payments.payment_issuance_jobs");
        jdbc.update("DELETE FROM payments.fraud_reviews");
        jdbc.update("DELETE FROM payments.payment_transactions");
        jdbc.update("DELETE FROM payments.payment_intents");
        jdbc.update("DELETE FROM payments.consumed_commands");
        intents = new JdbcIssuanceStore(jdbc);
        jobs = new JdbcIssuanceJobStore(jdbc);
        receipts = new JdbcIssuanceReceiptStore(jdbc);
        var atomic = new TransactionTemplateAtomic(new DataSourceTransactionManager(dataSource));
        var settings = new IssuanceSettings(PeyChargeMode.QR, 2, Duration.ofMinutes(10),
                new DepositLimits(100_000_000L, Duration.ofSeconds(3600)), "Anticipo de cita");
        var async = new AsyncIssuanceSettings(4, 1, 100, 10, Duration.ofSeconds(120), Duration.ofMinutes(2),
                Duration.ofMinutes(2), Duration.ofSeconds(50));
        DomainEventPublisherPort events = (key, payload) -> jdbc.update(
                "INSERT INTO public.it_events(routing_key,event_id) VALUES (?,?)", key, eventIdOf(payload));
        var contacts = (PayerContactPort) (clinic, request) -> Optional.of(new PayerContact(PATIENT, null));
        var pseudonymizer = new HmacPatientPseudonymizer("gemini_test_h3e_pseudonym_key", "test-kid");
        acceptance = new IssuanceAcceptanceService(intents, contacts, pseudonymizer, events, jobs, atomic, settings,
                async, clock);

        ClinicPeyAccountPort accounts = new ClinicPeyAccountPort() {
            public Optional<ClinicPeyAccount> findByClinic(UUID clinic) {
                return Optional.of(new ClinicPeyAccount(clinic, "01TESTACCOUNT", UUID.randomUUID(), true));
            }
            public void save(ClinicPeyAccount account) { throw new UnsupportedOperationException(); }
        };
        DepositPolicyPort policies = new DepositPolicyPort() {
            public Optional<DepositPolicy> findByClinic(UUID clinic) {
                return Optional.of(DepositPolicy.fixed(clinic, true, DEPOSIT, Duration.ofSeconds(900)));
            }
            public void save(DepositPolicy policy) { throw new UnsupportedOperationException(); }
        };
        FraudAssessmentPort fraud = request -> new PreQrResponse("1.0", UUID.randomUUID(), request.requestId(),
                request.paymentIntentId(), "PRE_QR", Decision.ALLOW, 5, "v1.0.0", List.of(), NOW.atOffset(ZoneOffset.UTC));
        HoldRenewalPort holds = (clinic, hold, until) -> new HoldRenewalPort.HoldRenewal.Renewed(NOW.plusSeconds(1800));
        PeyClient pey = new PeyClient() {
            public PeyChargeResult createCharge(PeyChargeRequest request) {
                peyCalls.incrementAndGet();
                transactionDuringPey.set(TransactionSynchronizationManager.isActualTransactionActive());
                activeConnectionsDuringPey.set(dataSource.getHikariPoolMXBean().getActiveConnections());
                if (peyEntered != null) {
                    peyEntered.countDown();
                    try { if (!peyRelease.await(8, TimeUnit.SECONDS)) throw new IllegalStateException("local fake timeout"); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException(e); }
                    try { Thread.sleep(3000); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException(e); }
                }
                return new PeyChargeResult.Accepted(new PeyCharge(request.intentId().toString(), "IDC-" + request.intentId(),
                        request.amountCents(), NOW.plusSeconds(request.expirationSeconds()), "qr_test_h3e"));
            }
            public PeyChargeLookupResult getCharge(String id, PeyChargeMode mode) { throw new UnsupportedOperationException(); }
        };
        PeyClientProvider clients = mock(PeyClientProvider.class);
        when(clients.forClinic(CLINIC)).thenReturn(pey);
        worker = new IssuanceWorker(intents, jobs, receipts, accounts, policies, fraud,
                new JdbcPreQrSignals(jdbc), holds, clients, events, atomic, settings, async,
                IssuanceMetricsPort.NOOP, clock);
    }

    @AfterEach void closePool() { if (dataSource != null) dataSource.close(); }

    @Test void acceptancePersistsQueuedIntentAndReadyJobAtomically() {
        UUID command = UUID.randomUUID();
        acceptance.accept(command(command));
        UUID intentId = PaymentEventIds.intentIdFor(command);
        assertEquals("QUEUED", status(intentId));
        assertEquals("READY", jobs.stateOf(intentId).orElseThrow().name());
        assertEquals(1, count(DomainEventRoutingKeys.PAYMENT_CODI_QUEUED));
        assertEquals(0, peyCalls.get());
    }

    @Test void slowPeyCallHoldsNoSpringTransactionOrPoolConnectionAndOnlyPostsOnce() throws Exception {
        UUID command = UUID.randomUUID();
        acceptance.accept(command(command));
        UUID intentId = PaymentEventIds.intentIdFor(command);
        var lease = jobs.claimNext("slow-worker", NOW, Duration.ofMinutes(2), 4, 1).orElseThrow();
        peyEntered = new CountDownLatch(1);
        peyRelease = new CountDownLatch(1);
        var executor = Executors.newSingleThreadExecutor();
        try {
            var processing = executor.submit(() -> worker.process(lease));
            assertTrue(peyEntered.await(5, TimeUnit.SECONDS));
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            // With a two-connection pool, one independent operation must finish while the external request waits.
            var query = Executors.newSingleThreadExecutor();
            try {
                assertEquals(1, query.submit(() -> jdbc.queryForObject("SELECT 1", Integer.class)).get(2, TimeUnit.SECONDS));
            } finally { query.shutdownNow(); }
            peyRelease.countDown();
            processing.get(5, TimeUnit.SECONDS);
            assertEquals(1, peyCalls.get());
            assertFalse(transactionDuringPey.get());
            assertEquals(0, activeConnectionsDuringPey.get());
            assertEquals("ISSUED", status(intentId));
            assertEquals(1, count(DomainEventRoutingKeys.PAYMENT_CODI_ISSUED));
        } finally { peyRelease.countDown(); executor.shutdownNow(); }
    }

    @Test void competingWorkersCanClaimOnlyOneLeaseAndOnlyOneCallsPey() throws Exception {
        UUID command = UUID.randomUUID();
        acceptance.accept(command(command));
        var pool = Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(() -> jobs.claimNext("worker-a", NOW, Duration.ofMinutes(2), 4, 1));
            var second = pool.submit(() -> jobs.claimNext("worker-b", NOW, Duration.ofMinutes(2), 4, 1));
            var firstLease = first.get();
            var secondLease = second.get();
            int claimed = (firstLease.isPresent() ? 1 : 0) + (secondLease.isPresent() ? 1 : 0);
            assertEquals(1, claimed);
            LeasedJob lease = firstLease.orElseGet(secondLease::orElseThrow);
            worker.process(lease);
            assertEquals(1, peyCalls.get());
        } finally { pool.shutdownNow(); }
    }

    @Test void sixQueuedJobsAcrossThreeClinicsHonorFourGlobalAndOnePerClinicInflightCaps() {
        UUID[] clinics = {CLINIC, UUID.fromString("20000000-0000-0000-0000-000000000002"),
                UUID.fromString("20000000-0000-0000-0000-000000000003")};
        for (UUID clinic : clinics) {
            for (int i = 0; i < 2; i++) seedQueuedJob(clinic);
        }
        List<LeasedJob> leases = new java.util.ArrayList<>();
        for (int i = 0; i < 4; i++) jobs.claimNext("capacity-worker-" + i, NOW,
                Duration.ofMinutes(2), 4, 1).ifPresent(leases::add);
        assertEquals(3, leases.size(), "cada una de las tres clínicas ocupa un slot y ninguna dobla slot");
        assertEquals(3, leases.stream().map(lease -> lease.job().clinicId()).distinct().count());
        assertTrue(jobs.claimNext("capacity-worker-extra", NOW, Duration.ofMinutes(2), 4, 1).isEmpty());
        LeasedJob freed = leases.get(0);
        assertTrue(jobs.complete(freed.job().intentId(), freed.leaseOwner(), freed.leaseGeneration()));
        assertTrue(jobs.claimNext("capacity-worker-next", NOW, Duration.ofMinutes(2), 4, 1).isPresent(),
                "al liberar el slot de una clínica, su segundo trabajo puede avanzar");
    }

    @Test void fullQueueRollsBackTheIntentAndCommandClaim() {
        UUID command = UUID.randomUUID();
        var otherIntent = UUID.randomUUID();
        UUID seededSourceEvent = UUID.randomUUID();
        assertEquals(CreateOutcome.CREATED, intents.createIntent(new IssuanceIntent(otherIntent, CLINIC, DOCTOR,
                REQUEST, HOLD, 1, DEPOSIT, PeyChargeMode.QR, 2, "a".repeat(64), "test-kid",
                PaymentIntentStatus.QUEUED), PATIENT, seededSourceEvent));
        var job = new IssuanceJob(otherIntent, IssuanceKind.REQUEST_RESOLVED, UUID.randomUUID(), CLINIC, REQUEST,
                HOLD, DOCTOR, 1, DEPOSIT, NOW.plusSeconds(1800), NOW.plusSeconds(1680), "QR", 2,
                "a".repeat(64), "test-kid", NOW);
        assertEquals(InsertJobResult.CREATED, jobs.insertIfCapacity(job, 1, 10));
        assertEquals(1, jobs.stats(NOW).ready());
        assertThrows(IssuanceCapacityExceededException.class, () -> {
            // Use a separate acceptance service with a one-job global cap to exercise rollback.
            var atomic = new TransactionTemplateAtomic(new DataSourceTransactionManager(dataSource));
            var settings = new IssuanceSettings(PeyChargeMode.QR, 2, Duration.ofMinutes(10),
                    new DepositLimits(100_000_000L, Duration.ofSeconds(3600)), "Anticipo de cita");
            var tight = new IssuanceAcceptanceService(intents,
                    (clinic, request) -> Optional.of(new PayerContact(PATIENT, null)),
                    new HmacPatientPseudonymizer("gemini_test_h3e_pseudonym_key", "test-kid"),
                    (key, payload) -> {}, jobs, atomic, settings,
                    new AsyncIssuanceSettings(4, 1, 1, 1, Duration.ofSeconds(120), Duration.ofMinutes(2),
                            Duration.ofMinutes(2), Duration.ofSeconds(50)), Clock.fixed(NOW, ZoneOffset.UTC));
            tight.accept(command(command));
        });
        UUID intent = PaymentEventIds.intentIdFor(command);
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM payments.payment_intents WHERE id=?", Integer.class, intent));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM payments.consumed_commands WHERE command_id=?", Integer.class, command));
    }

    @Test void crashBeforeBarrierRecoversWithFencingAndEmitsOnce() {
        UUID command = UUID.randomUUID();
        acceptance.accept(command(command));
        UUID intentId = PaymentEventIds.intentIdFor(command);
        LeasedJob first = jobs.claimNext("worker-before", NOW, Duration.ofSeconds(30), 4, 1).orElseThrow();
        assertEquals(1, jobs.recoverExpiredLeases(NOW.plusSeconds(31)));
        clock.set(NOW.plusSeconds(31));
        LeasedJob recovered = jobs.claimNext("worker-after", clock.instant(), Duration.ofMinutes(2), 4, 1).orElseThrow();
        assertTrue(recovered.leaseGeneration() > first.leaseGeneration());
        worker.process(recovered);
        assertEquals("ISSUED", status(intentId));
        assertEquals(1, peyCalls.get());
        assertEquals(1, count(DomainEventRoutingKeys.PAYMENT_CODI_ISSUED));
    }

    @Test void crashAfterCallStartedNeverClaimsAgainOrRepeatsPost() {
        UUID command = UUID.randomUUID();
        acceptance.accept(command(command));
        UUID intentId = PaymentEventIds.intentIdFor(command);
        LeasedJob lease = jobs.claimNext("worker-crashed", NOW, Duration.ofSeconds(30), 4, 1).orElseThrow();
        var atomic = new TransactionTemplateAtomic(new DataSourceTransactionManager(dataSource));
        atomic.run(() -> {
            assertTrue(jobs.heartbeat(intentId, lease.leaseOwner(), lease.leaseGeneration(), NOW.plusSeconds(120)));
            assertTrue(intents.casStatus(intentId, PaymentIntentStatus.QUEUED, PaymentIntentStatus.ASSESSING, null));
            assertTrue(intents.casStatus(intentId, PaymentIntentStatus.ASSESSING, PaymentIntentStatus.ISSUING, null));
            assertTrue(jobs.markCallStarted(intentId, lease.leaseOwner(), lease.leaseGeneration(), NOW, NOW));
            return null;
        });
        // Simula la muerte inmediatamente tras confirmar CALL_STARTED: aunque llegue a invocarse, ya no hace POST.
        worker.process(lease);
        assertEquals(0, peyCalls.get());
        assertEquals("CALL_STARTED", jobs.stateOf(intentId).orElseThrow().name());
        assertEquals("ISSUING", status(intentId));
        assertTrue(jobs.closeOrphan(intentId, NOW.plusSeconds(121)));
        assertEquals("NEEDS_REVIEW", jobs.stateOf(intentId).orElseThrow().name());
        assertTrue(jobs.claimNext("worker-recovery", NOW.plusSeconds(122), Duration.ofMinutes(2), 4, 1).isEmpty());
        assertEquals(0, peyCalls.get());
    }

    @Test void lateAcceptedResponseIsStoredButExpiredQrIsNotDelivered() throws Exception {
        UUID command = UUID.randomUUID();
        acceptance.accept(command(command));
        UUID intentId = PaymentEventIds.intentIdFor(command);
        LeasedJob lease = jobs.claimNext("late-worker", NOW, Duration.ofMinutes(2), 4, 1).orElseThrow();
        peyEntered = new CountDownLatch(1);
        peyRelease = new CountDownLatch(1);
        var executor = Executors.newSingleThreadExecutor();
        try {
            var processing = executor.submit(() -> worker.process(lease));
            assertTrue(peyEntered.await(5, TimeUnit.SECONDS));
            clock.set(NOW.plus(Duration.ofMinutes(20)));
            peyRelease.countDown();
            processing.get(5, TimeUnit.SECONDS);
        } finally { peyRelease.countDown(); executor.shutdownNow(); }
        assertTrue(receipts.find(intentId).isPresent(), "recibo duro conservado aunque ya no sea entregable");
        assertNotEquals("ISSUED", status(intentId));
        assertEquals(0, count(DomainEventRoutingKeys.PAYMENT_CODI_ISSUED));
        assertEquals("NEEDS_REVIEW", jobs.stateOf(intentId).orElseThrow().name());
    }

    @Test void readyJobPastAcceptanceDeadlineFailsInOneTransaction() {
        UUID command = UUID.randomUUID();
        acceptance.accept(command(command));
        UUID intentId = PaymentEventIds.intentIdFor(command);
        clock.set(NOW.plus(Duration.ofMinutes(29)));
        assertEquals(1, worker.sweepExpiredBeforeStart(10));
        assertEquals("ISSUE_FAILED", status(intentId));
        assertEquals("DONE", jobs.stateOf(intentId).orElseThrow().name());
        assertEquals(1, count(DomainEventRoutingKeys.PAYMENT_CODI_FAILED));
        assertEquals("ACCEPTANCE_DEADLINE_EXPIRED", jdbc.queryForObject(
                "SELECT failure_reason FROM payments.payment_intents WHERE id=?", String.class, intentId));
    }

    private IssuanceCommand command(UUID eventId) {
        return IssuanceCommand.requestResolved(eventId, CLINIC, UUID.randomUUID(), HOLD, DOCTOR, DEPOSIT,
                NOW.plus(Duration.ofMinutes(30)));
    }
    private void seedQueuedJob(UUID clinic) {
        UUID id = UUID.randomUUID();
        UUID source = UUID.randomUUID();
        UUID request = UUID.randomUUID();
        UUID hold = UUID.randomUUID();
        IssuanceIntent intent = new IssuanceIntent(id, clinic, DOCTOR, request, hold, 1, DEPOSIT,
                PeyChargeMode.QR, 2, "a".repeat(64), "test-kid", PaymentIntentStatus.QUEUED);
        assertEquals(CreateOutcome.CREATED, intents.createIntent(intent, PATIENT, source));
        IssuanceJob job = new IssuanceJob(id, IssuanceKind.REQUEST_RESOLVED, source, clinic, request, hold,
                DOCTOR, 1, DEPOSIT, NOW.plus(Duration.ofMinutes(30)), NOW.plus(Duration.ofMinutes(28)),
                "QR", 2, "a".repeat(64), "test-kid", NOW);
        assertEquals(InsertJobResult.CREATED, jobs.insertIfCapacity(job, 100, 10));
    }
    private String status(UUID id) { return jdbc.queryForObject("SELECT status FROM payments.payment_intents WHERE id=?", String.class, id); }
    private int count(String key) { return jdbc.queryForObject("SELECT count(*) FROM public.it_events WHERE routing_key=?", Integer.class, key); }
    private static String eventIdOf(Object event) {
        try { return String.valueOf(event.getClass().getMethod("eventId").invoke(event)); }
        catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
    }

    private static final class MutableClock extends Clock {
        private volatile Instant instant;
        private MutableClock(Instant instant) { this.instant = instant; }
        void set(Instant instant) { this.instant = instant; }
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return instant; }
    }
}
