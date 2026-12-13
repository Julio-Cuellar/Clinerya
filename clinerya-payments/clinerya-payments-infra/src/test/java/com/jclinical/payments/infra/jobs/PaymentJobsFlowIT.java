package com.jclinical.payments.infra.jobs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.messaging.outbox.JdbcOutboxStore;
import com.jclinical.messaging.outbox.OutboxDomainEventPublisher;
import com.jclinical.payments.domain.agenda.HoldReadPort;
import com.jclinical.payments.domain.agenda.HoldStatus;
import com.jclinical.payments.domain.agenda.HoldView;
import com.jclinical.payments.domain.conflict.HardConflictService;
import com.jclinical.payments.domain.jobs.JobsReport;
import com.jclinical.payments.domain.jobs.JobsSettings;
import com.jclinical.payments.domain.jobs.PaymentJobsService;
import com.jclinical.payments.domain.pey.PeyCharge;
import com.jclinical.payments.domain.pey.PeyChargeLookupResult;
import com.jclinical.payments.domain.pey.PeyChargeMode;
import com.jclinical.payments.domain.pey.PeyChargeRequest;
import com.jclinical.payments.domain.pey.PeyChargeResult;
import com.jclinical.payments.domain.pey.PeyClient;
import com.jclinical.payments.domain.pey.PeyClientProvider;
import com.jclinical.payments.domain.pey.PeyPayment;
import com.jclinical.payments.domain.review.ReviewCaseService;
import com.jclinical.payments.domain.webhook.WebhookProcessingService;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcIntentLinks;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcIntentSettlement;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcPaymentIntents;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcPaymentLedger;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcPostWebhookContext;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcReviewCases;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcWebhookDispatchInbox;
import com.jclinical.payments.infra.config.TransactionTemplateAtomic;
import com.jclinical.payments.infra.events.OutboxPaymentEvents;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * B12 de punta a punta contra PostgreSQL real, con {@code PeyClient} siempre doble: expiracion, cierre, conciliacion,
 * concurrencia entre instancias, CAS perdido, atomicidad y el camino pago-recuperado → bandeja → B8 → RISK_PENDING.
 * Opcional: solo corre con {@code PAYMENTS_IT_JDBC_URL}; BORRA tablas. Ver {@code tools/migrations/payments_b12_jobs_it.sh}.
 */
@EnabledIfEnvironmentVariable(named = "PAYMENTS_IT_JDBC_URL", matches = ".+")
class PaymentJobsFlowIT {

    private static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final String HMAC = "d47fa2a6db32613347f906babf5a64373fce80dfb5e5741ab304c53822e46cd3";
    /** Reloj de la prueba = hora real al cargar la clase: {@code updated_at} lo fija la base con {@code now()}. */
    private static final Instant NOW = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
    private static final Set<String> SETTLED = Set.of("codi.qr.payment_received", "codi.pn.payment_received");

    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final JobsSettings settings = JobsSettings.defaults();
    private DriverManagerDataSource dataSource;
    private JdbcTemplate jdbc;
    private TransactionTemplateAtomic atomic;
    private ScriptedPey pey;

    @BeforeEach
    void setUp() {
        dataSource = new DriverManagerDataSource(System.getenv("PAYMENTS_IT_JDBC_URL"),
                System.getenv().getOrDefault("PAYMENTS_IT_JDBC_USER", "postgres"),
                System.getenv().getOrDefault("PAYMENTS_IT_JDBC_PASSWORD", ""));
        jdbc = new JdbcTemplate(dataSource);
        for (String table : new String[]{"messaging.outbox_events", "payments.payment_review_case_log",
                "payments.payment_review_cases", "payments.payment_transactions", "payments.fraud_reviews",
                "payments.pey_webhook_inbox", "payments.payment_intents"}) {
            jdbc.update("DELETE FROM " + table);
        }
        atomic = new TransactionTemplateAtomic(new DataSourceTransactionManager(dataSource));
        pey = new ScriptedPey();
    }

    // ------------------------------------------------------------------ ensamblado

    private PaymentJobsService service(DomainEventPublisherPort publisher) {
        OutboxPaymentJobEvents events = new OutboxPaymentJobEvents(publisher, clock);
        JdbcPaymentIntents intents = new JdbcPaymentIntents(jdbc);
        ReviewCaseService cases = new ReviewCaseService(new JdbcReviewCases(jdbc), intents, new JdbcPaymentLedger(jdbc),
                new OutboxPaymentEvents(publisher, clock), com.jclinical.payments.domain.review.CaseNotificationPort.NONE,
                atomic, clock, UUID::randomUUID);
        PeyClientProvider clients = mock(PeyClientProvider.class);
        when(clients.forClinic(CLINIC)).thenReturn(pey);
        return new PaymentJobsService(new JdbcPaymentJobsStore(jdbc), clients, events, cases::openMissingFormalCases,
                new LoggingPaymentJobsMonitor(), atomic, settings, clock);
    }

    private DomainEventPublisherPort realOutbox() {
        return new OutboxDomainEventPublisher(new JdbcOutboxStore(jdbc), json, clock);
    }

    private PaymentJobsService service() {
        return service(realOutbox());
    }

    private WebhookProcessingService b8() {
        JdbcPaymentIntents intents = new JdbcPaymentIntents(jdbc);
        HoldReadPort holds = id -> new HoldView(id, HoldStatus.ACTIVE, NOW.plusSeconds(600));
        HardConflictService conflicts = new HardConflictService(new JdbcPaymentLedger(jdbc), intents,
                new JdbcReviewCases(jdbc), holds, atomic, clock, UUID::randomUUID);
        return new WebhookProcessingService(new JdbcWebhookDispatchInbox(jdbc, SETTLED), new JdbcIntentLinks(jdbc),
                intents, conflicts, new JdbcIntentSettlement(jdbc), new JdbcPostWebhookContext(jdbc), holds,
                new OutboxPaymentEvents(realOutbox(), clock), atomic, clock, 3);
    }

    // ------------------------------------------------------------------ datos

    private UUID seed(String status, Duration age, String chargeId, Instant expiresAt) {
        UUID id = UUID.randomUUID();
        UUID request = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO payments.payment_intents (id, clinic_id, doctor_staff_id, appointment_request_id, hold_id,
                    patient_id, patient_hmac, channel, status, amount_cents, attempt_number, pey_charge_id, expires_at,
                    updated_at)
                VALUES (?, ?, gen_random_uuid(), ?, gen_random_uuid(), gen_random_uuid(), ?, 'QR', ?, 15000, 2, ?, ?, ?)
                """, id, CLINIC, request, HMAC, status, chargeId, expiresAt == null ? null : Timestamp.from(expiresAt),
                Timestamp.from(NOW.minus(age)));
        return id;
    }

    private String status(UUID id) {
        return jdbc.queryForObject("SELECT status FROM payments.payment_intents WHERE id = ?", String.class, id);
    }

    private List<JsonNode> outbox(String routingKey) {
        List<JsonNode> out = new ArrayList<>();
        for (String payload : jdbc.queryForList(
                "SELECT payload FROM messaging.outbox_events WHERE routing_key = ? ORDER BY seq", String.class, routingKey)) {
            try {
                out.add(json.readTree(payload));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
        return out;
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    /** Doble de Pey con respuestas programadas; nunca emite. */
    static final class ScriptedPey implements PeyClient {
        final Map<String, PeyChargeLookupResult> results = new java.util.concurrent.ConcurrentHashMap<>();
        final AtomicInteger lookups = new AtomicInteger();
        volatile Runnable duringLookup = () -> { };

        @Override
        public PeyChargeResult createCharge(PeyChargeRequest request) {
            throw new AssertionError("B12 jamas emite un cobro");
        }

        @Override
        public PeyChargeLookupResult getCharge(String chargeId, PeyChargeMode mode) {
            lookups.incrementAndGet();
            duringLookup.run();
            return results.getOrDefault(chargeId, new PeyChargeLookupResult.Inconclusive());
        }

        void noPayments(String chargeId) {
            results.put(chargeId, new PeyChargeLookupResult.Found(new PeyCharge(chargeId, chargeId, 0, null, null), List.of()));
        }

        void paid(String chargeId, String transactionId, long cents, Instant paidAt) {
            results.put(chargeId, new PeyChargeLookupResult.Found(new PeyCharge(chargeId, chargeId, 0, null, null),
                    List.of(new PeyPayment(transactionId, cents, paidAt))));
        }
    }

    // ------------------------------------------------------------------ expiracion

    @Test
    void anIssuedIntentPastTheGraceWithNoPaymentExpiresAndAutomationIsToldTheSuspension() throws Exception {
        UUID id = seed("ISSUED", Duration.ofMinutes(30), "qr_1", NOW.minus(settings.expiryGrace()).minusSeconds(1));
        pey.noPayments("qr_1");

        assertEquals(1, service().expireIssued());

        assertEquals("EXPIRED", status(id));
        List<JsonNode> suspended = outbox("payment.codi.suspended");
        assertEquals(1, suspended.size());
        assertEquals(id.toString(), suspended.get(0).get("intentId").asText());
        assertEquals(2, suspended.get(0).get("attemptNumber").asInt());
        assertEquals("INTENT_EXPIRED", suspended.get(0).get("reason").asText());
    }

    @Test
    void anIssuedIntentExactlyOnTheGraceBoundaryDoesNotExpire() {
        UUID id = seed("ISSUED", Duration.ofMinutes(30), "qr_1", NOW.minus(settings.expiryGrace()));
        pey.noPayments("qr_1");

        assertEquals(0, service().expireIssued());

        assertEquals("ISSUED", status(id));
        assertEquals(0, pey.lookups.get());
    }

    @Test
    void aPaidChargeTheWebhookNeverBroughtDoesNotExpireAndB8TakesItToRiskPendingThroughTheInbox() throws Exception {
        UUID id = seed("ISSUED", Duration.ofMinutes(30), "qr_1", NOW.minusSeconds(600));
        Instant paidAt = NOW.minusSeconds(700);
        pey.paid("qr_1", "tx_missed", 15_000L, paidAt);

        assertEquals(0, service().expireIssued());
        assertEquals(0, service().expireIssued(), "ejecutarlo otra vez no duplica nada");

        assertEquals("ISSUED", status(id));
        assertEquals(1, count("payments.pey_webhook_inbox"));
        assertEquals(0, outbox("payment.codi.suspended").size());

        assertEquals(1, b8().processPending(10).advanced());

        assertEquals("RISK_PENDING", status(id));
        assertEquals(1, count("payments.payment_transactions"));
        assertEquals("tx_missed", jdbc.queryForObject("SELECT transaction_id FROM payments.payment_transactions", String.class));
        List<JsonNode> requested = outbox("fraud.assessment.requested");
        assertEquals(1, requested.size());
        assertEquals(id.toString(), requested.get(0).get("paymentIntentId").asText());
        assertEquals(15_000L, requested.get(0).get("paidAmountCents").asLong());
    }

    @Test
    void anUnresolvedInboxRowKeepsTheIntentIssuedAndPeyIsNeverAsked() {
        UUID id = seed("ISSUED", Duration.ofMinutes(30), "qr_1", NOW.minusSeconds(600));
        jdbc.update("""
                INSERT INTO payments.pey_webhook_inbox (webhook_id, webhook_timestamp, event_type, transaction_id,
                    charge_id, raw_body, status, received_at, attempts)
                VALUES ('msg_1', now(), 'codi.qr.payment_received', 'tx_1', 'qr_1', '{}', 'FAILED', now(), 3)
                """);
        pey.noPayments("qr_1");

        assertEquals(0, service().expireIssued());

        assertEquals("ISSUED", status(id));
        assertEquals(0, pey.lookups.get());
    }

    @Test
    void anInconclusiveLookupLeavesTheIntentIssuedForTheNextRun() {
        UUID id = seed("ISSUED", Duration.ofMinutes(30), "qr_1", NOW.minusSeconds(600));

        assertEquals(0, service().expireIssued());
        assertEquals("ISSUED", status(id));

        pey.noPayments("qr_1");
        assertEquals(1, service().expireIssued());
        assertEquals("EXPIRED", status(id));
    }

    @Test
    void ifTheWebhookWinsTheRaceWhileTheLookupIsInFlightTheExpiryCasIsLostWithNoEvent() {
        UUID id = seed("ISSUED", Duration.ofMinutes(30), "qr_1", NOW.minusSeconds(600));
        pey.noPayments("qr_1");
        pey.duringLookup = () -> jdbc.update("UPDATE payments.payment_intents SET status = 'RISK_PENDING' WHERE id = ?", id);

        assertEquals(0, service().expireIssued());

        assertEquals("RISK_PENDING", status(id));
        assertEquals(0, count("messaging.outbox_events"));
    }

    @Test
    void ifTheOutboxFailsTheExpiryIsRolledBackAndTheNextRunRetries() {
        UUID id = seed("ISSUED", Duration.ofMinutes(30), "qr_1", NOW.minusSeconds(600));
        pey.noPayments("qr_1");

        assertThrows(IllegalStateException.class, () -> service((key, payload) -> {
            throw new IllegalStateException("outbox caido");
        }).expireIssued());

        assertEquals("ISSUED", status(id));
        assertEquals(1, service().expireIssued());
        assertEquals("EXPIRED", status(id));
    }

    @Test
    void eightInstancesExpiringTheSameIntentAtOnceProduceExactlyOneTransitionAndOneEvent() throws Exception {
        UUID id = seed("ISSUED", Duration.ofMinutes(30), "qr_1", NOW.minusSeconds(600));
        pey.noPayments("qr_1");
        int instances = 8;
        ExecutorService pool = Executors.newFixedThreadPool(instances);
        CountDownLatch go = new CountDownLatch(1);
        List<Callable<Integer>> tasks = new ArrayList<>();
        for (int i = 0; i < instances; i++) {
            PaymentJobsService instance = service();
            tasks.add(() -> {
                go.await();
                return instance.expireIssued();
            });
        }
        List<Future<Integer>> futures = new ArrayList<>();
        for (Callable<Integer> task : tasks) {
            futures.add(pool.submit(task));
        }
        go.countDown();
        int total = 0;
        for (Future<Integer> future : futures) {
            total += future.get();
        }
        pool.shutdown();

        assertEquals(1, total, "solo una instancia gana el CAS");
        assertEquals("EXPIRED", status(id));
        assertEquals(1, outbox("payment.codi.suspended").size());
    }

    @Test
    void twoInstancesRecoveringTheSameMissedPaymentInsertASingleInboxRow() throws Exception {
        seed("ISSUED", Duration.ofMinutes(30), "qr_1", NOW.minusSeconds(600));
        pey.paid("qr_1", "tx_1", 15_000L, NOW.minusSeconds(700));
        ExecutorService pool = Executors.newFixedThreadPool(6);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            PaymentJobsService instance = service();
            futures.add(pool.submit(() -> {
                go.await();
                return instance.expireIssued();
            }));
        }
        go.countDown();
        for (Future<Integer> future : futures) {
            future.get();
        }
        pool.shutdown();

        assertEquals(1, count("payments.pey_webhook_inbox"));
    }

    // ------------------------------------------------------------------ cierre

    @Test
    void anExpiredIntentIsClosedWhichFreesTheLiveIndexAndAutomationReceivesFailedForThatAttempt() throws Exception {
        UUID id = seed("EXPIRED", settings.closeAfter().plusSeconds(5), "qr_1", NOW.minusSeconds(900));
        pey.noPayments("qr_1");
        UUID request = jdbc.queryForObject("SELECT appointment_request_id FROM payments.payment_intents WHERE id = ?", UUID.class, id);

        assertEquals(1, service().closeExpired());

        assertEquals("CLOSED", status(id));
        List<JsonNode> failed = outbox("payment.codi.failed");
        assertEquals(1, failed.size());
        assertEquals(id.toString(), failed.get(0).get("intentId").asText());
        assertEquals(request.toString(), failed.get(0).get("requestId").asText());
        assertEquals(2, failed.get(0).get("attemptNumber").asInt());
        assertEquals("PAYMENT_EXPIRED", failed.get(0).get("reason").asText());
        // el indice de intent vivo ya no bloquea: se puede crear el intento siguiente de la misma solicitud
        jdbc.update("""
                INSERT INTO payments.payment_intents (id, clinic_id, doctor_staff_id, appointment_request_id,
                    patient_id, patient_hmac, channel, status, amount_cents, attempt_number)
                VALUES (gen_random_uuid(), ?, gen_random_uuid(), ?, gen_random_uuid(), ?, 'QR', 'ASSESSING', 15000, 3)
                """, CLINIC, request, HMAC);
        assertEquals(2, count("payments.payment_intents WHERE appointment_request_id = '" + request + "'"));
    }

    @Test
    void aLatePaymentFoundWhileClosingKeepsTheIntentExpiredAndB8RegistersItWithAReviewCaseNotAConfirmation() throws Exception {
        UUID id = seed("EXPIRED", settings.closeAfter().plusSeconds(5), "qr_1", NOW.minusSeconds(900));
        pey.paid("qr_1", "tx_late", 15_000L, NOW.minusSeconds(100)); // despues de expires_at: pago tardio

        assertEquals(0, service().closeExpired());
        b8().processPending(10);

        assertEquals("REVIEW_REQUIRED", status(id), "paidAt posterior a la vigencia: caso LATE, nunca RISK_PENDING");
        assertEquals(0, outbox("payment.codi.failed").size());
        assertEquals(1, count("payments.payment_transactions"));
    }

    // ------------------------------------------------------------------ huerfanos, antifraude y UNKNOWN

    @Test
    void runAllMovesOrphansTimesOutFraudAndSendsUnknownToManualReviewWithFormalCases() throws Exception {
        UUID assessing = seed("ASSESSING", settings.orphanAfter().plusSeconds(5), null, null);
        UUID issuing = seed("ISSUING", settings.orphanAfter().plusSeconds(5), null, null);
        UUID risk = seed("RISK_PENDING", settings.fraudTimeoutAfter().plusSeconds(5), "qr_r", NOW.minusSeconds(900));
        UUID unknown = seed("UNKNOWN", settings.unknownReviewAfter().plusSeconds(5), null, null);
        UUID young = seed("ISSUING", Duration.ofSeconds(10), null, null);

        JobsReport report = service().runAll();

        assertEquals(0, report.failedStages());
        assertEquals("ISSUE_FAILED", status(assessing));
        assertEquals("UNKNOWN", status(issuing));
        assertEquals("REVIEW_REQUIRED", status(risk));
        assertEquals("REVIEW_REQUIRED", status(unknown));
        assertEquals("ISSUING", status(young));
        assertEquals(2, report.casesCreated());
        assertEquals(Set.of("FRAUD_TIMEOUT", "RECONCILIATION"), new java.util.HashSet<>(jdbc.queryForList(
                "SELECT case_type FROM payments.payment_review_cases", String.class)));
        assertEquals(List.of(assessing.toString()), outbox("payment.codi.failed").stream().map(n -> n.get("intentId").asText()).toList());
        assertEquals(3, outbox("payment.codi.suspended").size());
        assertEquals(0, pey.lookups.get(), "ninguno tenia chargeId consultable");

        // una segunda ejecucion no cambia nada ni duplica casos ni eventos
        int events = count("messaging.outbox_events");
        JobsReport again = service().runAll();
        assertFalse(again.anyTransition());
        assertEquals(events, count("messaging.outbox_events"));
        assertEquals(2, count("payments.payment_review_cases"));
    }

    @Test
    void anOrphanIssuingThatB6FinishedMeanwhileKeepsItsIssuedStateBecauseTheCasIsLost() {
        UUID issuing = seed("ISSUING", settings.orphanAfter().plusSeconds(5), null, null);
        PaymentJobsService service = service();
        // B6 termina justo despues de que B12 leyo el candidato
        jdbc.update("UPDATE payments.payment_intents SET status = 'ISSUED', pey_charge_id = 'qr_x', expires_at = ? WHERE id = ?",
                Timestamp.from(NOW.plusSeconds(600)), issuing);

        assertEquals(0, service.markOrphanIssuingUnknown());

        assertEquals("ISSUED", status(issuing));
        assertEquals(0, count("messaging.outbox_events"));
    }

    @Test
    void anUnknownIntentWhoseChargeB6AttachedIsLookedUpAndAPaymentGoesThroughTheInbox() {
        UUID unknown = seed("UNKNOWN", settings.unknownReviewAfter().plusSeconds(5), "qr_att", NOW.plusSeconds(600));
        pey.paid("qr_att", "tx_att", 15_000L, NOW.minusSeconds(3000));

        assertEquals(0, service().reconcileUnknown());

        assertEquals("UNKNOWN", status(unknown));
        assertEquals(1, count("payments.pey_webhook_inbox"));
        assertEquals(1, b8().processPending(10).advanced(), "UNKNOWN → RISK_PENDING por la bandeja (R-04a)");
        assertEquals("RISK_PENDING", status(unknown));
    }

    @Test
    void theSnapshotReadsRealCountsAndAges() {
        seed("UNKNOWN", Duration.ofMinutes(40), null, null);
        seed("ISSUING", Duration.ofMinutes(10), null, null);

        Map<com.jclinical.payments.domain.intent.PaymentIntentStatus, com.jclinical.payments.domain.jobs.StatusStat> stats =
                new JdbcPaymentJobsStore(jdbc).statusStats();

        assertTrue(stats.containsKey(com.jclinical.payments.domain.intent.PaymentIntentStatus.UNKNOWN));
        assertEquals(1, stats.get(com.jclinical.payments.domain.intent.PaymentIntentStatus.ISSUING).count());
    }
}
