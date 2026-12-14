package com.jclinical.payments.infra.issuance;

import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.payments.domain.account.ClinicPeyAccount;
import com.jclinical.payments.domain.account.ClinicPeyAccountPort;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.Decision;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.PreQrResponse;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.issuance.CodiIssuanceService;
import com.jclinical.payments.domain.issuance.HoldRenewalPort;
import com.jclinical.payments.domain.issuance.HoldRenewalPort.HoldRenewal;
import com.jclinical.payments.domain.issuance.IssuanceCommand;
import com.jclinical.payments.domain.issuance.IssuanceOutcomes;
import com.jclinical.payments.domain.issuance.IssuanceReport;
import com.jclinical.payments.domain.issuance.IssuanceSettings;
import com.jclinical.payments.domain.issuance.PayerContact;
import com.jclinical.payments.domain.issuance.PaymentEventIds;
import com.jclinical.payments.domain.pey.PeyCharge;
import com.jclinical.payments.domain.pey.PeyChargeLookupResult;
import com.jclinical.payments.domain.pey.PeyChargeMode;
import com.jclinical.payments.domain.pey.PeyChargeRequest;
import com.jclinical.payments.domain.pey.PeyChargeResult;
import com.jclinical.payments.domain.pey.PeyClient;
import com.jclinical.payments.domain.pey.PeyClientProvider;
import com.jclinical.payments.domain.policy.DepositLimits;
import com.jclinical.payments.domain.policy.DepositPolicy;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcIssuanceStore;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcPreQrSignals;
import com.jclinical.payments.infra.config.TransactionTemplateAtomic;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * B6/B6b de punta a punta contra PostgreSQL real, con el servicio de dominio y los adaptadores JDBC reales y dobles de
 * Pey, Agenda y antifraude (jamas Pey real). Prueba el orden de transacciones de §6.1: durante la llamada a Agenda y a
 * Pey no hay transaccion de Payments abierta y ninguna fila de Payments esta bloqueada (otra conexion toma
 * {@code FOR UPDATE NOWAIT} sobre el intent y sobre el comando). Tambien E4/E5 con hilos reales y la atomicidad del
 * cambio de estado con el evento. Opcional: solo con {@code PAYMENTS_IT_JDBC_URL}; usar una base desechable.
 */
@EnabledIfEnvironmentVariable(named = "PAYMENTS_IT_JDBC_URL", matches = ".+")
class CodiIssuanceFlowIT {

    private static final Instant NOW = Instant.parse("2026-12-14T16:00:00Z");
    private static final Instant VALID_UNTIL = NOW.plus(Duration.ofMinutes(30));
    private static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID REQUEST = UUID.fromString("30000000-0000-0000-0000-000000000001");
    private static final UUID HOLD = UUID.fromString("60000000-0000-0000-0000-000000000001");
    private static final UUID DOCTOR = UUID.fromString("70000000-0000-0000-0000-000000000001");
    private static final UUID PATIENT = UUID.fromString("80000000-0000-0000-0000-000000000001");
    private static final long DEPOSIT = 15_000L;

    private String url;
    private String user;
    private String password;
    private JdbcTemplate jdbc;
    private final AtomicInteger peyCalls = new AtomicInteger();
    private final AtomicInteger renewCalls = new AtomicInteger();
    private final List<String> probeFailures = new ArrayList<>();
    private volatile Decision decision = Decision.ALLOW;
    private volatile boolean failEventPublishing;
    private CodiIssuanceService service;

    @BeforeEach
    void setUp() {
        url = System.getenv("PAYMENTS_IT_JDBC_URL");
        user = System.getenv().getOrDefault("PAYMENTS_IT_JDBC_USER", "postgres");
        password = System.getenv().getOrDefault("PAYMENTS_IT_JDBC_PASSWORD", "");
        DriverManagerDataSource dataSource = new DriverManagerDataSource(url, user, password);
        jdbc = new JdbcTemplate(dataSource);
        jdbc.update("CREATE TABLE IF NOT EXISTS public.it_events (id serial PRIMARY KEY, routing_key text NOT NULL, event_id text NOT NULL)");
        jdbc.update("DELETE FROM public.it_events");
        jdbc.update("DELETE FROM payments.fraud_reviews");
        jdbc.update("DELETE FROM payments.payment_transactions");
        jdbc.update("DELETE FROM payments.payment_intents");
        jdbc.update("DELETE FROM payments.consumed_commands");
        peyCalls.set(0);
        renewCalls.set(0);
        probeFailures.clear();
        decision = Decision.ALLOW;
        failEventPublishing = false;

        JdbcIssuanceStore store = new JdbcIssuanceStore(jdbc);
        DomainEventPublisherPort events = (routingKey, payload) -> {
            if (failEventPublishing) {
                throw new IllegalStateException("outbox caido");
            }
            jdbc.update("INSERT INTO public.it_events (routing_key, event_id) VALUES (?, ?)", routingKey,
                    eventIdOf(payload));
        };
        ClinicPeyAccountPort accounts = new ClinicPeyAccountPort() {
            @Override
            public Optional<ClinicPeyAccount> findByClinic(UUID clinicId) {
                return Optional.of(new ClinicPeyAccount(clinicId, "01ACCOUNTULID", UUID.randomUUID(), true));
            }

            @Override
            public void save(ClinicPeyAccount account) {
                throw new UnsupportedOperationException();
            }
        };
        com.jclinical.payments.domain.policy.DepositPolicyPort policies = new com.jclinical.payments.domain.policy.DepositPolicyPort() {
            @Override
            public Optional<DepositPolicy> findByClinic(UUID clinicId) {
                return Optional.of(DepositPolicy.fixed(clinicId, true, DEPOSIT, Duration.ofSeconds(900)));
            }

            @Override
            public void save(DepositPolicy policy) {
                throw new UnsupportedOperationException();
            }
        };
        FraudAssessmentPort fraud = request -> new PreQrResponse("1.0", UUID.randomUUID(), request.requestId(),
                request.paymentIntentId(), "PRE_QR", decision, decision == Decision.ALLOW ? 5 : 90, "v1.0.0", List.of(),
                NOW.atOffset(ZoneOffset.UTC));
        HoldRenewalPort holds = (clinicId, holdId, requested) -> {
            probeNoPaymentsRowIsLocked("renewHold");
            renewCalls.incrementAndGet();
            return new HoldRenewal.Renewed(NOW.plus(Duration.ofMinutes(40)));
        };
        PeyClient pey = new PeyClient() {
            @Override
            public PeyChargeResult createCharge(PeyChargeRequest request) {
                probeNoPaymentsRowIsLocked("createCharge");
                peyCalls.incrementAndGet();
                return new PeyChargeResult.Accepted(new PeyCharge(request.intentId().toString(),
                        "IDC-" + request.intentId(), request.amountCents(), NOW.plusSeconds(request.expirationSeconds()),
                        "qr-secret-text"));
            }

            @Override
            public PeyChargeLookupResult getCharge(String chargeId, PeyChargeMode mode) {
                throw new UnsupportedOperationException();
            }
        };
        IssuanceSettings settings = new IssuanceSettings(PeyChargeMode.QR, 2, Duration.ofMinutes(10),
                new DepositLimits(100_000_000L, Duration.ofSeconds(3600)), "Anticipo de cita");
        PeyClientProvider clients = mock(PeyClientProvider.class);
        when(clients.forClinic(CLINIC)).thenReturn(pey);
        service = new CodiIssuanceService(store, (clinicId, requestId) -> Optional.of(new PayerContact(PATIENT, null)),
                new HmacPatientPseudonymizer("un-secreto-de-prueba-largo-123456", "v1"), accounts, policies, fraud,
                new JdbcPreQrSignals(jdbc), holds, clients, events,
                new TransactionTemplateAtomic(new DataSourceTransactionManager(dataSource)), settings,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static String eventIdOf(Object payload) {
        try {
            return String.valueOf(payload.getClass().getMethod("eventId").invoke(payload));
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException(failure);
        }
    }

    /**
     * Desde OTRA conexion: ningun intent ni comando de Payments esta bloqueado (NOWAIT falla si una transaccion abierta
     * tiene la fila), y el hilo que llama no esta dentro de una transaccion.
     */
    private void probeNoPaymentsRowIsLocked(String where) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            probeFailures.add(where + ": hay una transaccion abierta durante la llamada externa");
        }
        try (Connection other = DriverManager.getConnection(url, user, password)) {
            other.setAutoCommit(false);
            for (String sql : new String[]{
                    "SELECT 1 FROM payments.payment_intents FOR UPDATE NOWAIT",
                    "SELECT 1 FROM payments.consumed_commands FOR UPDATE NOWAIT",
                    "SELECT 1 FROM payments.fraud_reviews FOR UPDATE NOWAIT"}) {
                try (PreparedStatement statement = other.prepareStatement(sql)) {
                    statement.execute();
                } catch (SQLException locked) {
                    probeFailures.add(where + ": fila bloqueada (" + sql + "): " + locked.getSQLState());
                    other.rollback();
                }
            }
            other.rollback();
        } catch (SQLException failure) {
            probeFailures.add(where + ": " + failure.getMessage());
        }
    }

    private static IssuanceCommand resolved(UUID eventId, UUID request) {
        return IssuanceCommand.requestResolved(eventId, CLINIC, request, HOLD, DOCTOR, DEPOSIT, VALID_UNTIL);
    }

    private String status(UUID intentId) {
        return jdbc.queryForObject("SELECT status FROM payments.payment_intents WHERE id = ?", String.class, intentId);
    }

    private int eventCount(String routingKey) {
        return jdbc.queryForObject("SELECT count(*) FROM public.it_events WHERE routing_key = ?", Integer.class, routingKey);
    }

    @Test
    void happyPathLeavesTheIntentIssuedPersistsTheChargeAndNoRowIsLockedDuringTheExternalCalls() {
        UUID eventId = UUID.randomUUID();

        IssuanceReport report = service.handle(resolved(eventId, REQUEST));

        UUID intentId = PaymentEventIds.intentIdFor(eventId);
        assertEquals(PaymentIntentStatus.ISSUED, report.intentStatus());
        assertEquals("ISSUED", status(intentId));
        assertEquals("IDC-" + intentId, jdbc.queryForObject("SELECT pey_charge_id FROM payments.payment_intents WHERE id = ?",
                String.class, intentId));
        assertEquals("qr-secret-text", jdbc.queryForObject("SELECT qr_payload FROM payments.payment_intents WHERE id = ?",
                String.class, intentId));
        assertEquals(IssuanceOutcomes.CREATED, jdbc.queryForObject(
                "SELECT outcome FROM payments.consumed_commands WHERE command_id = ?", String.class, eventId));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM payments.fraud_reviews WHERE payment_intent_id = ?",
                Integer.class, intentId));
        assertEquals(1, eventCount(DomainEventRoutingKeys.PAYMENT_CODI_ISSUED));
        assertEquals(1, renewCalls.get());
        assertEquals(1, peyCalls.get());
        assertEquals(List.of(), probeFailures, "ninguna fila de Payments bloqueada ni TX abierta durante Agenda/Pey");
    }

    @Test
    void anExpiredEventLeavesZeroIntentsOneRejectedCommandAndNoExternalCalls() {
        IssuanceCommand late = IssuanceCommand.requestResolved(UUID.randomUUID(), CLINIC, REQUEST, HOLD, DOCTOR, DEPOSIT,
                NOW.minusSeconds(1));

        IssuanceReport report = service.handle(late);

        assertEquals(IssuanceOutcomes.REJECTED_EXPIRED, report.outcome());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM payments.payment_intents", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM payments.consumed_commands WHERE outcome = 'REJECTED_EXPIRED'",
                Integer.class));
        assertEquals(1, eventCount(DomainEventRoutingKeys.PAYMENT_CODI_FAILED));
        assertEquals(0, peyCalls.get());
        assertEquals(0, renewCalls.get());
        // el replay reemite el mismo failed (mismo eventId) y sigue sin intent
        service.handle(late);
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM payments.payment_intents", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT count(DISTINCT event_id) FROM public.it_events", Integer.class));
    }

    @Test
    void preQrBlockFailsTheIntentAndWritesTheFailedEventInTheSameTransaction() {
        decision = Decision.BLOCK;
        UUID eventId = UUID.randomUUID();

        IssuanceReport report = service.handle(resolved(eventId, REQUEST));

        assertEquals(PaymentIntentStatus.ISSUE_FAILED, report.intentStatus());
        assertEquals("RISK_BLOCKED", jdbc.queryForObject("SELECT failure_reason FROM payments.payment_intents WHERE id = ?",
                String.class, PaymentEventIds.intentIdFor(eventId)));
        assertEquals(1, eventCount(DomainEventRoutingKeys.PAYMENT_CODI_FAILED));
        assertEquals(0, peyCalls.get());
        assertEquals(0, renewCalls.get());
    }

    @Test
    void ifTheEventCannotBeWrittenTheStateChangeRollsBackWithIt() {
        decision = Decision.BLOCK;
        failEventPublishing = true;
        UUID eventId = UUID.randomUUID();

        assertThrows(IllegalStateException.class, () -> service.handle(resolved(eventId, REQUEST)));

        // TX1 (intent ASSESSING) ya estaba confirmada; la TX del fallo revirtio el CAS junto con el evento.
        assertEquals("ASSESSING", status(PaymentEventIds.intentIdFor(eventId)));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM public.it_events", Integer.class));

        // el replay (reentrega) reanuda PRE_QR sobre el intent ASSESSING y ahora si deja el estado y el evento
        failEventPublishing = false;
        IssuanceReport replay = service.handle(resolved(eventId, REQUEST));
        assertTrue(replay.replay());
        assertEquals("ISSUE_FAILED", status(PaymentEventIds.intentIdFor(eventId)));
        assertEquals(1, eventCount(DomainEventRoutingKeys.PAYMENT_CODI_FAILED));
    }

    @Test
    void theSameEventDeliveredByManyThreadsCreatesOneIntentCallsPeyOnceAndPublishesIssuedOnce() throws Exception {
        UUID eventId = UUID.randomUUID();

        List<IssuanceReport> reports = runConcurrently(8, () -> service.handle(resolved(eventId, REQUEST)));

        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM payments.payment_intents", Integer.class));
        assertEquals(1, peyCalls.get());
        assertEquals(1, renewCalls.get());
        assertEquals(1, eventCount(DomainEventRoutingKeys.PAYMENT_CODI_ISSUED));
        assertEquals(1, reports.stream().filter(r -> !r.replay()).count());
        assertEquals("ISSUED", status(PaymentEventIds.intentIdFor(eventId)));
    }

    @Test
    void differentEventsForTheSameRequestCreateExactlyOneLiveIntent() throws Exception {
        List<IssuanceReport> reports = runConcurrentlyDistinct(8, eventId -> service.handle(resolved(eventId, REQUEST)));

        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM payments.payment_intents", Integer.class));
        assertEquals(1, reports.stream().filter(r -> IssuanceOutcomes.CREATED.equals(r.outcome())).count());
        assertEquals(7, reports.stream().filter(r -> IssuanceOutcomes.REJECTED_LIVE_INTENT.equals(r.outcome())).count());
        assertEquals(1, peyCalls.get());
    }

    @Test
    void aRetryOverALiveIntentIsRejectedAndItsReplayAfterTheIndexIsFreedStillNeverCreatesTheIntent() {
        service.handle(resolved(UUID.randomUUID(), REQUEST));
        UUID commandId = UUID.randomUUID();
        UUID proposed = UUID.randomUUID();
        IssuanceCommand retry = IssuanceCommand.retryRequested(commandId, CLINIC, REQUEST, proposed, HOLD, DOCTOR, 2,
                DEPOSIT, VALID_UNTIL);

        IssuanceReport first = service.handle(retry);
        assertEquals(IssuanceOutcomes.REJECTED_LIVE_INTENT, first.outcome());
        assertEquals(1, eventCount(DomainEventRoutingKeys.PAYMENT_RETRY_REJECTED));

        jdbc.update("UPDATE payments.payment_intents SET status = 'CLOSED' WHERE appointment_request_id = ?", REQUEST);
        IssuanceReport replay = service.handle(retry);

        assertTrue(replay.replay());
        assertEquals(IssuanceOutcomes.REJECTED_LIVE_INTENT, replay.outcome());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM payments.payment_intents WHERE id = ?", Integer.class,
                proposed));
        assertEquals(1, jdbc.queryForObject("SELECT count(DISTINCT event_id) FROM public.it_events WHERE routing_key = ?",
                Integer.class, DomainEventRoutingKeys.PAYMENT_RETRY_REJECTED));

        // un comando nuevo (otro id) con el indice ya libre si crea el intento 2 con el intentId impuesto
        UUID secondCommand = UUID.randomUUID();
        UUID secondProposed = UUID.randomUUID();
        IssuanceReport created = service.handle(IssuanceCommand.retryRequested(secondCommand, CLINIC, REQUEST,
                secondProposed, HOLD, DOCTOR, 2, DEPOSIT, VALID_UNTIL));
        assertEquals(IssuanceOutcomes.CREATED, created.outcome());
        assertEquals("ISSUED", status(secondProposed));
        assertEquals(2, jdbc.queryForObject("SELECT attempt_number FROM payments.payment_intents WHERE id = ?",
                Integer.class, secondProposed));
    }

    // ---------------------------------------------------------------- utilidades de concurrencia

    private <T> List<T> runConcurrently(int threads, Callable<T> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<T>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                return task.call();
            }));
        }
        start.countDown();
        List<T> results = new ArrayList<>();
        for (Future<T> future : futures) {
            results.add(future.get(60, TimeUnit.SECONDS));
        }
        pool.shutdownNow();
        return results;
    }

    private List<IssuanceReport> runConcurrentlyDistinct(int threads, java.util.function.Function<UUID, IssuanceReport> task)
            throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<IssuanceReport>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            UUID eventId = UUID.randomUUID();
            futures.add(pool.submit(() -> {
                start.await();
                return task.apply(eventId);
            }));
        }
        start.countDown();
        List<IssuanceReport> results = new ArrayList<>();
        for (Future<IssuanceReport> future : futures) {
            results.add(future.get(60, TimeUnit.SECONDS));
        }
        pool.shutdownNow();
        assertFalse(results.isEmpty());
        return results;
    }
}
