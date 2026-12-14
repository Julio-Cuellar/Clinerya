package com.jclinical.payments.domain.issuance.async;

import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.core.events.PaymentCodiQueuedEvent;
import com.jclinical.core.events.PaymentRetryRejectedEvent;
import com.jclinical.core.events.PaymentCodiFailedEvent;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.issuance.*;
import com.jclinical.payments.domain.pey.PeyChargeMode;
import com.jclinical.payments.domain.policy.DepositLimits;
import com.jclinical.payments.domain.tx.Atomic;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class IssuanceAcceptanceServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-13T12:00:00Z");
    private static final UUID COMMAND = UUID.randomUUID();
    private static final UUID CLINIC = UUID.randomUUID();
    private static final UUID REQUEST = UUID.randomUUID();
    private static final UUID HOLD = UUID.randomUUID();
    private static final UUID DOCTOR = UUID.randomUUID();

    @Test
    void acceptsOnceAndPublishesQueuedOnlyAfterJobWasInserted() {
        Fixture f = new Fixture(InsertJobResult.CREATED);

        IssuanceReport report = f.service.accept(command());

        assertEquals(IssuanceOutcomes.CREATED, report.outcome());
        assertEquals(PaymentIntentStatus.QUEUED, report.intentStatus());
        assertEquals(1, f.store.created.size());
        assertEquals(PaymentIntentStatus.QUEUED, f.store.created.getFirst().status());
        assertEquals(1, f.jobs.inserted.size());
        assertEquals(NOW.plus(Duration.ofMinutes(28)), f.jobs.inserted.getFirst().acceptanceDeadline());
        assertEquals(DomainEventRoutingKeys.PAYMENT_CODI_QUEUED, f.events.getFirst().routingKey);
        PaymentCodiQueuedEvent queued = (PaymentCodiQueuedEvent) f.events.getFirst().payload;
        assertEquals(PaymentEventIds.queuedEventId(command().intentId()), queued.eventId());
        assertEquals(command().intentId(), queued.intentId());
        assertEquals(1, f.metrics.accepted);
    }

    @Test
    void capacityRejectionWritesNothingAndDoesNotPublish() {
        Fixture f = new Fixture(InsertJobResult.GLOBAL_CAPACITY_FULL);

        assertThrows(IssuanceCapacityExceededException.class, () -> f.service.accept(command()));

        assertTrue(f.store.created.isEmpty());
        assertTrue(f.jobs.inserted.isEmpty());
        assertTrue(f.events.isEmpty());
        assertEquals(List.of("GLOBAL"), f.metrics.rejections);
    }

    @Test
    void clinicCapacityRejectionIsMeasuredWithoutWriting() {
        Fixture f = new Fixture(InsertJobResult.CLINIC_CAPACITY_FULL);
        assertThrows(IssuanceCapacityExceededException.class, () -> f.service.accept(command()));
        assertTrue(f.store.created.isEmpty());
        assertTrue(f.jobs.inserted.isEmpty());
        assertEquals(List.of("CLINIC"), f.metrics.rejections);
    }

    @Test
    void duplicateCommandReturnsOriginalOutcomeWithoutAnotherJobOrEvent() {
        Fixture f = new Fixture(InsertJobResult.CREATED);
        f.service.accept(command());
        f.store.claimed = false;
        f.store.consumed = Optional.of(new ConsumedCommand(COMMAND, IssuanceOutcomes.CREATED, REQUEST, null));
        f.store.source = Optional.of(intent(PaymentIntentStatus.QUEUED));

        IssuanceReport replay = f.service.accept(command());

        assertTrue(replay.replay());
        assertEquals(PaymentIntentStatus.QUEUED, replay.intentStatus());
        assertEquals(1, f.store.created.size());
        assertEquals(1, f.jobs.inserted.size());
        assertEquals(1, f.events.size());
    }

    @Test
    void expiredRequestFailsWithoutIntentOrJobAndPublishesFailed() {
        Fixture f = new Fixture(InsertJobResult.CREATED);
        var report = f.service.accept(IssuanceCommand.requestResolved(COMMAND, CLINIC, REQUEST, HOLD, DOCTOR,
                12_500, NOW.minusSeconds(1)));
        assertEquals(IssuanceOutcomes.REJECTED_EXPIRED, report.outcome());
        assertTrue(f.store.created.isEmpty());
        assertTrue(f.jobs.inserted.isEmpty());
        assertInstanceOf(PaymentCodiFailedEvent.class, f.events.getFirst().payload);
    }

    @Test
    void retryRejectionPublishesRetryRejectedAndReplayDoesNotCreateAnotherIntent() {
        Fixture f = new Fixture(InsertJobResult.CREATED);
        f.store.createOutcome = CreateOutcome.ATTEMPT_EXISTS;
        IssuanceCommand retry = IssuanceCommand.retryRequested(COMMAND, CLINIC, REQUEST, UUID.randomUUID(), HOLD,
                DOCTOR, 2, 12_500, NOW.plusSeconds(1800));
        var first = f.service.accept(retry);
        assertEquals(IssuanceOutcomes.REJECTED_ATTEMPT_EXISTS, first.outcome());
        assertInstanceOf(PaymentRetryRejectedEvent.class, f.events.getFirst().payload);
        f.store.claimed = false;
        var replay = f.service.accept(retry);
        assertTrue(replay.replay());
        assertEquals(0, f.jobs.inserted.size());
    }

    @Test
    void missingPayerFailsClosedBeforeCreatingIntent() {
        Fixture f = new Fixture(InsertJobResult.CREATED);
        f.noPayer = true;
        assertThrows(IllegalStateException.class, () -> f.service.accept(command()));
        assertTrue(f.store.created.isEmpty());
        assertTrue(f.jobs.inserted.isEmpty());
    }

    private static IssuanceCommand command() {
        return IssuanceCommand.requestResolved(COMMAND, CLINIC, REQUEST, HOLD, DOCTOR, 12_500, NOW.plusSeconds(1800));
    }

    private static IssuanceIntent intent(PaymentIntentStatus state) {
        IssuanceCommand c = command();
        return new IssuanceIntent(c.intentId(), c.clinicId(), c.doctorStaffId(), c.requestId(), c.holdId(),
                c.attemptNumber(), c.depositCents(), PeyChargeMode.QR, 2, "a".repeat(64), "test-kid", state);
    }

    private static final class Fixture {
        final FakeIssuanceStore store = new FakeIssuanceStore();
        final FakeJobs jobs;
        final List<Published> events = new ArrayList<>();
        final CountingMetrics metrics = new CountingMetrics();
        boolean noPayer;
        final IssuanceAcceptanceService service;

        Fixture(InsertJobResult insertResult) {
            jobs = new FakeJobs(insertResult);
            DomainEventPublisherPort publisher = (key, payload) -> events.add(new Published(key, payload));
            PayerContactPort contacts = (clinicId, requestId) -> noPayer ? Optional.empty()
                    : Optional.of(new PayerContact(UUID.randomUUID(), null));
            PatientPseudonymizer pseudonymizer = new PatientPseudonymizer() {
                public String pseudonym(UUID clinicId, UUID patientId) { return "a".repeat(64); }
                public String keyId() { return "test-kid"; }
            };
            IssuanceSettings settings = new IssuanceSettings(PeyChargeMode.QR, 2, Duration.ofMinutes(10),
                    new DepositLimits(100_000, Duration.ofHours(1)), "Anticipo de cita");
            AsyncIssuanceSettings async = new AsyncIssuanceSettings(4, 1, 100, 10, Duration.ofSeconds(90),
                    Duration.ofMinutes(2), Duration.ofMinutes(2), Duration.ofSeconds(50));
            Atomic transaction = new Atomic() {
                public <T> T run(java.util.function.Supplier<T> work) {
                    try { return work.get(); }
                    catch (RuntimeException failure) {
                        store.created.clear();
                        jobs.inserted.clear();
                        events.clear();
                        throw failure;
                    }
                }
            };
            service = new IssuanceAcceptanceService(store, contacts, pseudonymizer, publisher, jobs, transaction,
                    settings, async, metrics, Clock.fixed(NOW, ZoneOffset.UTC));
        }
    }

    private record Published(String routingKey, Object payload) { }

    private static final class CountingMetrics implements IssuanceMetricsPort {
        int accepted;
        final List<String> rejections = new ArrayList<>();
        public void accepted() { accepted++; }
        public void capacityRejected(String scope) { rejections.add(scope); }
    }

    private static final class FakeJobs implements IssuanceJobStore {
        final InsertJobResult result;
        final List<IssuanceJob> inserted = new ArrayList<>();
        FakeJobs(InsertJobResult result) { this.result = result; }
        public InsertJobResult insertIfCapacity(IssuanceJob job, int global, int clinic) { inserted.add(job); return result; }
        public Optional<IssuanceJob> find(UUID id) { return Optional.empty(); }
        public Optional<IssuanceJobState> stateOf(UUID id) { return Optional.empty(); }
        public Optional<LeasedJob> claimNext(String owner, Instant now, Duration lease, int global, int clinic) { return Optional.empty(); }
        public boolean heartbeat(UUID id, String owner, long generation, Instant until) { return false; }
        public boolean markCallStarted(UUID id, String owner, long generation, Instant started, Instant now) { return false; }
        public boolean recordBounds(UUID id, String owner, long generation, Instant hold, Instant qr) { return false; }
        public boolean releaseToReady(UUID id, String owner, long generation, Instant at, String code) { return false; }
        public boolean complete(UUID id, String owner, long generation) { return false; }
        public boolean markNeedsReview(UUID id, String code) { return false; }
        public boolean closeOrphan(UUID id, Instant now) { return false; }
        public int recoverExpiredLeases(Instant now) { return 0; }
        public List<UUID> findExpiredBeforeStart(Instant now, int limit) { return List.of(); }
        public boolean closeExpiredBeforeStart(UUID id, Instant now) { return false; }
        public JobQueueStats stats(Instant now) { return new JobQueueStats(0, 0, Duration.ZERO); }
    }

    private static final class FakeIssuanceStore implements IssuanceStore {
        boolean claimed = true;
        CreateOutcome createOutcome = CreateOutcome.CREATED;
        Optional<ConsumedCommand> consumed = Optional.empty();
        Optional<IssuanceIntent> source = Optional.empty();
        final List<IssuanceIntent> created = new ArrayList<>();
        public boolean claimCommand(UUID commandId, UUID requestId) { return claimed; }
        public Optional<ConsumedCommand> findCommand(UUID id) { return consumed; }
        public void resolveCommand(UUID id, String outcome, String reason) { consumed = Optional.of(new ConsumedCommand(id, outcome, REQUEST, reason)); }
        public CreateOutcome createIntent(IssuanceIntent intent, UUID patient, UUID sourceId) { created.add(intent); return createOutcome; }
        public Optional<IssuanceIntent> findBySourceEvent(UUID id) { return source; }
        public boolean casStatus(UUID id, PaymentIntentStatus expected, PaymentIntentStatus next, String reason) { return false; }
        public boolean markIssued(UUID id, String charge, Instant expires, String qr, byte[] png) { return false; }
        public boolean markCancelledWithCharge(UUID id, String charge, Instant expires, String qr, String reason) { return false; }
        public boolean attachChargeToUnknown(UUID id, String charge, Instant expires, String qr) { return false; }
        public void recordPreQrReview(UUID id, UUID clinic, UUID request, FraudAssessmentPort.PreQrResponse response) { }
    }
}
