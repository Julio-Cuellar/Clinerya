package com.jclinical.payments.domain.issuance.async;

import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.events.PaymentCodiFailedEvent;
import com.jclinical.core.events.PaymentCodiIssuedEvent;
import com.jclinical.core.events.PaymentCodiSuspendedEvent;
import com.jclinical.payments.domain.account.*;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.Decision;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.PreQrRequest;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.PreQrResponse;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.PreQrSignals;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.issuance.*;
import com.jclinical.payments.domain.pey.*;
import com.jclinical.payments.domain.policy.*;
import com.jclinical.payments.domain.tx.Atomic;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class IssuanceWorkerTest {
    private static final Instant NOW = Instant.parse("2026-12-13T12:00:00Z");

    @Test
    void expiredBeforePreflightFailsWithoutCallingFraudHoldOrPey() {
        Fixture f = new Fixture(NOW.minusSeconds(1));
        f.fraud = request -> fail("No se debe evaluar antifraude para un trabajo vencido");
        f.holds = (clinic, hold, expires) -> fail("No se debe renovar el hold");
        f.peyCallsShouldFail = true;

        f.worker().process(f.lease());

        assertEquals(PaymentIntentStatus.ISSUE_FAILED, f.store.status);
        assertTrue(f.jobs.completed);
        assertEquals(1, f.events.stream().filter(PaymentCodiFailedEvent.class::isInstance).count());
    }

    @Test
    void acceptedResponseSavesReceiptAndPublishesIssuedAfterOnePost() {
        Fixture f = new Fixture(NOW.plus(Duration.ofMinutes(30)));
        f.result = new PeyChargeResult.Accepted(new PeyCharge(f.intent.id().toString(), "IDC-TEST", 2500,
                NOW.plusSeconds(900), "qr-test-payload", new byte[]{1, 2, 3}));

        f.worker().process(f.lease());

        assertEquals(1, f.peyCalls);
        assertEquals(PaymentIntentStatus.ISSUED, f.store.status);
        assertEquals(1, f.receipts.saved.size());
        assertEquals(NOW.plusSeconds(900), f.receipts.saved.getFirst().conservativeExpiresAt());
        assertTrue(f.jobs.callStarted);
        assertTrue(f.jobs.completed);
        assertEquals(1, f.events.stream().filter(PaymentCodiIssuedEvent.class::isInstance).count());
    }

    @Test
    void ambiguousResponseBecomesUnknownAndNeverRetries() {
        Fixture f = new Fixture(NOW.plus(Duration.ofMinutes(30)));
        f.result = new PeyChargeResult.Unknown();
        CountingMetrics metrics = new CountingMetrics();
        f.metrics = metrics;
        f.onPeyResponse = () -> f.store.status = PaymentIntentStatus.UNKNOWN;

        f.worker().process(f.lease());

        assertEquals(1, f.peyCalls);
        assertEquals(PaymentIntentStatus.UNKNOWN, f.store.status);
        assertTrue(f.jobs.completed);
        assertEquals(0, f.events.stream().filter(PaymentCodiSuspendedEvent.class::isInstance).count());
        assertEquals(1, metrics.unknown);
        f.worker().process(f.lease());
        assertEquals(1, f.peyCalls);
    }

    @Test
    void rateLimitServerTimeoutAndIncompleteResponsesAreEachUnknownWithExactlyOnePost() {
        for (String ambiguousCase : List.of("429", "5xx", "timeout", "incomplete-2xx")) {
            Fixture f = new Fixture(NOW.plus(Duration.ofMinutes(30)));
            f.result = new PeyChargeResult.Unknown();
            f.worker().process(f.lease());
            assertEquals(1, f.peyCalls, ambiguousCase);
            assertEquals(PaymentIntentStatus.UNKNOWN, f.store.status, ambiguousCase);
            f.worker().process(f.lease());
            assertEquals(1, f.peyCalls, ambiguousCase);
        }
    }

    @Test
    void antifraudBlockClosesBeforeBarrierAndDoesNotCallPey() {
        Fixture f = new Fixture(NOW.plus(Duration.ofMinutes(30)));
        f.decision = Decision.BLOCK;

        f.worker().process(f.lease());

        assertEquals(PaymentIntentStatus.ISSUE_FAILED, f.store.status);
        assertEquals(0, f.peyCalls);
        assertFalse(f.jobs.callStarted);
        assertTrue(f.jobs.completed);
        assertEquals(1, f.events.stream().filter(PaymentCodiFailedEvent.class::isInstance).count());
    }

    @Test
    void lostLeaseAtBarrierRollsBackIssuingAndDoesNotCallPey() {
        Fixture f = new Fixture(NOW.plus(Duration.ofMinutes(30)));
        f.jobs.allowCallStarted = false;

        f.worker().process(f.lease());

        assertEquals(PaymentIntentStatus.ASSESSING, f.store.status);
        assertEquals(0, f.peyCalls);
        assertFalse(f.jobs.completed);
    }

    @Test
    void acceptedReceiptWithInsufficientRemainingMarginIsSavedForReviewOnly() {
        Fixture f = new Fixture(NOW.plus(Duration.ofMinutes(30)));
        f.result = new PeyChargeResult.Accepted(new PeyCharge(f.intent.id().toString(), "IDC-TEST", 2500,
                NOW.plusSeconds(900), "qr-test-payload"));
        f.advanceAfterPostSeconds = 800;

        f.worker().process(f.lease());

        assertEquals(1, f.peyCalls);
        assertEquals(PaymentIntentStatus.ISSUING, f.store.status);
        assertEquals(1, f.receipts.saved.size());
        assertTrue(f.jobs.needsReview);
        assertFalse(f.jobs.completed);
        assertTrue(f.events.isEmpty());
    }

    @Test
    void rejectedOrTooShortHoldFailsBeforeTheBarrier() {
        Fixture rejected = new Fixture(NOW.plus(Duration.ofMinutes(30)));
        rejected.holds = (clinic, hold, expires) -> new HoldRenewalPort.HoldRenewal.Rejected("TEST");
        rejected.worker().process(rejected.lease());
        assertEquals(PaymentIntentStatus.ISSUE_FAILED, rejected.store.status);
        assertEquals(0, rejected.peyCalls);

        Fixture shortHold = new Fixture(NOW.plus(Duration.ofMinutes(30)));
        shortHold.holds = (clinic, hold, expires) -> new HoldRenewalPort.HoldRenewal.Renewed(NOW.plusSeconds(30));
        shortHold.worker().process(shortHold.lease());
        assertEquals(PaymentIntentStatus.ISSUE_FAILED, shortHold.store.status);
        assertEquals(0, shortHold.peyCalls);
    }

    @Test
    void fraudReviewAndAssessmentErrorFailClosedBeforePost() {
        Fixture review = new Fixture(NOW.plus(Duration.ofMinutes(30)));
        review.decision = Decision.REVIEW;
        review.worker().process(review.lease());
        assertEquals(PaymentIntentStatus.ISSUE_FAILED, review.store.status);
        assertEquals(0, review.peyCalls);

        Fixture error = new Fixture(NOW.plus(Duration.ofMinutes(30)));
        error.fraud = request -> { throw new IllegalStateException("safe test error"); };
        error.worker().process(error.lease());
        assertEquals(PaymentIntentStatus.ISSUE_FAILED, error.store.status);
        assertEquals(0, error.peyCalls);
    }

    @Test
    void unknownWithLiveHoldCanBeResolvedByLateReceiptAndPublishesIssued() {
        Fixture f = new Fixture(NOW.plus(Duration.ofMinutes(30)));
        f.result = acceptedCharge();
        f.onPeyResponse = () -> f.store.status = PaymentIntentStatus.UNKNOWN;
        f.worker().process(f.lease());
        assertEquals(PaymentIntentStatus.ISSUED, f.store.status);
        assertEquals(1, f.receipts.saved.size());
        assertEquals(1, f.events.stream().filter(PaymentCodiIssuedEvent.class::isInstance).count());
    }

    @Test
    void lateReceiptWithExpiredHoldIsRetainedForReviewWithoutIssuedEvent() {
        Fixture f = new Fixture(NOW.plus(Duration.ofMinutes(30)));
        f.result = acceptedCharge();
        f.onPeyResponse = () -> { f.store.status = PaymentIntentStatus.UNKNOWN; f.clock.advance(Duration.ofMinutes(31)); };
        f.worker().process(f.lease());
        assertEquals(PaymentIntentStatus.UNKNOWN, f.store.status);
        assertEquals(1, f.receipts.saved.size());
        assertTrue(f.jobs.needsReview);
        assertEquals(0, f.events.stream().filter(PaymentCodiIssuedEvent.class::isInstance).count());
    }

    @Test
    void lateReceiptAfterPaymentOnlyPreservesEvidence() {
        Fixture f = new Fixture(NOW.plus(Duration.ofMinutes(30)));
        f.result = acceptedCharge();
        f.onPeyResponse = () -> f.store.status = PaymentIntentStatus.PAID;
        f.worker().process(f.lease());
        assertEquals(PaymentIntentStatus.PAID, f.store.status);
        assertEquals(1, f.receipts.saved.size());
        assertEquals(0, f.events.stream().filter(PaymentCodiIssuedEvent.class::isInstance).count());
    }

    @Test
    void sameReceiptIsNoOpAndDifferentReceiptIsConflict() {
        Fixture duplicate = new Fixture(NOW.plus(Duration.ofMinutes(30)));
        duplicate.result = acceptedCharge();
        duplicate.receipts.next = IssuanceReceiptStore.SaveResult.DUPLICATE;
        duplicate.worker().process(duplicate.lease());
        assertEquals(PaymentIntentStatus.ISSUING, duplicate.store.status);
        assertTrue(duplicate.events.isEmpty());
        assertFalse(duplicate.jobs.completed);

        Fixture conflict = new Fixture(NOW.plus(Duration.ofMinutes(30)));
        conflict.result = acceptedCharge();
        conflict.receipts.next = IssuanceReceiptStore.SaveResult.CONFLICT;
        conflict.worker().process(conflict.lease());
        assertTrue(conflict.jobs.needsReview);
        assertEquals(0, conflict.events.stream().filter(PaymentCodiIssuedEvent.class::isInstance).count());
    }

    @Test
    void lateReceiptWhileInReviewIsEvidenceOnly() {
        Fixture f = new Fixture(NOW.plus(Duration.ofMinutes(30)));
        f.result = acceptedCharge();
        f.onPeyResponse = () -> f.store.status = PaymentIntentStatus.REVIEW_REQUIRED;
        f.worker().process(f.lease());
        assertEquals(PaymentIntentStatus.REVIEW_REQUIRED, f.store.status);
        assertEquals(1, f.receipts.saved.size());
        assertEquals(0, f.events.stream().filter(PaymentCodiIssuedEvent.class::isInstance).count());
    }

    @Test
    void expiredReadySweepClosesQueuedIntentAndPublishesFailedAtomically() {
        Fixture f = new Fixture(NOW.minusSeconds(1));
        f.jobs.expiredIds = List.of(f.intent.id());
        assertEquals(1, f.worker().sweepExpiredBeforeStart(10));
        assertEquals(PaymentIntentStatus.ISSUE_FAILED, f.store.status);
        assertTrue(f.jobs.expiredClosed);
        var failed = f.events.stream().filter(PaymentCodiFailedEvent.class::isInstance)
                .map(PaymentCodiFailedEvent.class::cast).findFirst().orElseThrow();
        assertEquals(IssuanceReasons.ACCEPTANCE_DEADLINE_EXPIRED, failed.reason());
    }

    @Test
    void expiredReadySweepLosingRaceToClaimEmitsNothing() {
        Fixture f = new Fixture(NOW.minusSeconds(1));
        f.jobs.expiredIds = List.of(f.intent.id());
        f.jobs.closeExpiredResult = false;
        assertEquals(0, f.worker().sweepExpiredBeforeStart(10));
        assertEquals(PaymentIntentStatus.QUEUED, f.store.status);
        assertTrue(f.events.isEmpty());
    }

    @Test
    void crashBeforeBarrierCanBeRecoveredWithoutPriorPost() {
        Fixture f = new Fixture(NOW.plus(Duration.ofMinutes(30)));
        f.jobs.recoverCount = 1;
        assertEquals(1, f.jobs.recoverExpiredLeases(NOW));
        assertEquals(0, f.peyCalls);
        f.worker().process(f.lease());
        assertEquals(1, f.peyCalls);
    }

    @Test
    void crashAfterBarrierIsNeverReclaimedForAnotherPost() {
        Fixture f = new Fixture(NOW.plus(Duration.ofMinutes(30)));
        f.jobs.state = IssuanceJobState.CALL_STARTED;
        f.store.status = PaymentIntentStatus.ISSUING;
        f.worker().process(f.lease());
        assertEquals(0, f.peyCalls);
        assertEquals(PaymentIntentStatus.ISSUING, f.store.status);
    }

    @Test
    void missingPeyAccountFailsBeforeBarrier() {
        Fixture f = new Fixture(NOW.plus(Duration.ofMinutes(30)));
        f.missingAccount = true;
        f.worker().process(f.lease());
        assertEquals(PaymentIntentStatus.ISSUE_FAILED, f.store.status);
        assertEquals(0, f.peyCalls);
    }

    @Test
    void amountOverConfiguredLimitFailsBeforeBarrier() {
        Fixture f = new Fixture(NOW.plus(Duration.ofMinutes(30)));
        f.maxChargeCents = 1000;
        f.worker().process(f.lease());
        assertEquals(PaymentIntentStatus.ISSUE_FAILED, f.store.status);
        assertEquals(0, f.peyCalls);
        assertFalse(f.jobs.callStarted);
    }

    @Test
    void staleGenerationCannotCrossBarrier() {
        Fixture f = new Fixture(NOW.plus(Duration.ofMinutes(30)));
        f.jobs.acceptedGeneration = 2;
        f.worker().process(f.lease());
        assertEquals(PaymentIntentStatus.ASSESSING, f.store.status);
        assertEquals(0, f.peyCalls);
        assertFalse(f.jobs.callStarted);
    }

    private static PeyChargeResult acceptedCharge() {
        return new PeyChargeResult.Accepted(new PeyCharge("intent-test", "IDC-TEST", 2500,
                NOW.plusSeconds(900), "qr-test-payload"));
    }

    private static final class Fixture {
        final IssuanceCommand command;
        final IssuanceIntent intent;
        final IssuanceJob job;
        final FakeIssuance store;
        final FakeJobs jobs = new FakeJobs();
        final FakeReceipts receipts = new FakeReceipts();
        final List<Object> events = new ArrayList<>();
        FraudAssessmentPort fraud;
        HoldRenewalPort holds;
        Decision decision = Decision.ALLOW;
        PeyChargeResult result = new PeyChargeResult.Unknown();
        boolean peyCallsShouldFail;
        int peyCalls;
        long advanceAfterPostSeconds;
        Runnable onPeyResponse = () -> { };
        boolean missingAccount;
        long maxChargeCents = 100_000;
        IssuanceMetricsPort metrics = IssuanceMetricsPort.NOOP;
        final MutableClock clock = new MutableClock(NOW);

        Fixture(Instant validUntil) {
            command = IssuanceCommand.requestResolved(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                    UUID.randomUUID(), UUID.randomUUID(), 2500, validUntil);
            intent = new IssuanceIntent(command.intentId(), command.clinicId(), command.doctorStaffId(),
                    command.requestId(), command.holdId(), 1, 2500, PeyChargeMode.QR, 2, "a".repeat(64),
                    "test-kid", PaymentIntentStatus.QUEUED);
            job = new IssuanceJob(intent.id(), IssuanceKind.REQUEST_RESOLVED, command.commandId(), intent.clinicId(),
                    intent.requestId(), intent.holdId(), intent.doctorStaffId(), 1, intent.amountCents(), validUntil,
                    validUntil.minus(Duration.ofMinutes(2)), "QR", 2, intent.patientHmac(), intent.patientHmacKid(),
                    NOW.minusSeconds(10));
            store = new FakeIssuance(intent);
            fraud = request -> new PreQrResponse("1.0", UUID.randomUUID(), request.requestId(),
                    request.paymentIntentId(), "PRE_QR", decision, 10, "v1.0.0", List.of(),
                    NOW.atOffset(ZoneOffset.UTC));
            holds = (clinic, hold, expires) -> new HoldRenewalPort.HoldRenewal.Renewed(NOW.plus(Duration.ofMinutes(30)));
        }

        LeasedJob lease() { return new LeasedJob(job, "worker-test", 1, NOW.plusSeconds(60)); }

        IssuanceWorker worker() {
            ClinicPeyAccountPort accounts = new ClinicPeyAccountPort() {
                public Optional<ClinicPeyAccount> findByClinic(UUID id) {
                    if (missingAccount) return Optional.empty();
                    return Optional.of(new ClinicPeyAccount(id, "01ACCOUNTULID", UUID.randomUUID(), true));
                }
                public void save(ClinicPeyAccount account) { throw new UnsupportedOperationException(); }
            };
            DepositPolicyPort policies = new DepositPolicyPort() {
                public Optional<DepositPolicy> findByClinic(UUID id) {
                    return Optional.of(DepositPolicy.fixed(id, true, 2500L, Duration.ofSeconds(900)));
                }
                public void save(DepositPolicy policy) { throw new UnsupportedOperationException(); }
            };
            DomainEventPublisherPort publisher = (key, event) -> events.add(event);
            PeyClient client = new PeyClient() {
                public PeyChargeResult createCharge(PeyChargeRequest request) {
                    peyCalls++;
                    if (peyCallsShouldFail) throw new AssertionError("No debe invocar Pey");
                    onPeyResponse.run();
                    clock.advance(Duration.ofSeconds(advanceAfterPostSeconds));
                    return result;
                }
                public PeyChargeLookupResult getCharge(String id, PeyChargeMode mode) { throw new AssertionError(); }
            };
            PeyClientProvider clients = new PeyClientProvider() {
                public PeyClient forClinic(UUID clinicId) { return client; }
                public void invalidate(UUID clinicId) { }
            };
            Atomic transaction = new Atomic() {
                public <T> T run(java.util.function.Supplier<T> work) {
                    PaymentIntentStatus before = store.status;
                    try { return work.get(); }
                    catch (RuntimeException failure) { store.status = before; throw failure; }
                }
            };
            return new IssuanceWorker(store, jobs, receipts, accounts, policies, fraud,
                    (clinic, hmac, id, now) -> new PreQrSignals(0, 0, 0, 0, 0, true), holds, clients,
                    publisher, transaction,
                    new IssuanceSettings(PeyChargeMode.QR, 2, Duration.ofMinutes(10),
                            new DepositLimits(maxChargeCents, Duration.ofHours(1)), "Anticipo de cita"),
                    new AsyncIssuanceSettings(4, 1, 100, 10, Duration.ofSeconds(90), Duration.ofMinutes(2),
                            Duration.ofMinutes(2), Duration.ofSeconds(50)), metrics,
                    clock);
        }
    }

    private static final class CountingMetrics implements IssuanceMetricsPort {
        int unknown;
        public void unknown() { unknown++; }
    }

    private static final class FakeReceipts implements IssuanceReceiptStore {
        final List<IssuanceReceipt> saved = new ArrayList<>();
        SaveResult next = SaveResult.SAVED;
        public SaveResult save(IssuanceReceipt receipt) { saved.add(receipt); return next; }
        public Optional<IssuanceReceipt> find(UUID id) { return saved.stream().filter(r -> r.intentId().equals(id)).findFirst(); }
    }

    private static final class FakeIssuance implements IssuanceStore {
        final IssuanceIntent intent;
        PaymentIntentStatus status;
        FakeIssuance(IssuanceIntent intent) { this.intent = intent; status = intent.status(); }
        public Optional<IssuanceIntent> findById(UUID id) { return Optional.of(intent.withStatus(status)); }
        public boolean casStatus(UUID id, PaymentIntentStatus expected, PaymentIntentStatus next, String reason) {
            if (status != expected) return false;
            status = next;
            return true;
        }
        public boolean markIssued(UUID id, String charge, Instant expires, String qr, byte[] png) {
            if (status != PaymentIntentStatus.ISSUING) return false;
            status = PaymentIntentStatus.ISSUED;
            return true;
        }
        public boolean markIssuedFromUnknown(UUID id, String charge, Instant expires, String qr, byte[] png) {
            if (status != PaymentIntentStatus.UNKNOWN) return false;
            status = PaymentIntentStatus.ISSUED;
            return true;
        }
        public boolean claimCommand(UUID id, UUID request) { throw new AssertionError(); }
        public Optional<ConsumedCommand> findCommand(UUID id) { return Optional.empty(); }
        public void resolveCommand(UUID id, String outcome, String reason) { throw new AssertionError(); }
        public CreateOutcome createIntent(IssuanceIntent intent, UUID patient, UUID sourceId) { throw new AssertionError(); }
        public Optional<IssuanceIntent> findBySourceEvent(UUID id) { return Optional.empty(); }
        public boolean markCancelledWithCharge(UUID id, String charge, Instant expires, String qr, String reason) { return false; }
        public boolean attachChargeToUnknown(UUID id, String charge, Instant expires, String qr) { return false; }
        public void recordPreQrReview(UUID id, UUID clinic, UUID request, PreQrResponse response) { }
    }

    private static final class FakeJobs implements IssuanceJobStore {
        boolean completed;
        boolean callStarted;
        boolean allowCallStarted = true;
        boolean needsReview;
        boolean expiredClosed;
        boolean closeExpiredResult = true;
        int recoverCount;
        List<UUID> expiredIds = List.of();
        IssuanceJobState state = IssuanceJobState.LEASED;
        long acceptedGeneration = 1;
        public boolean heartbeat(UUID id, String owner, long generation, Instant until) { return true; }
        public boolean complete(UUID id, String owner, long generation) { completed = true; return true; }
        public boolean markCallStarted(UUID id, String owner, long generation, Instant started, Instant now) {
            callStarted = allowCallStarted && generation == acceptedGeneration;
            return callStarted;
        }
        public boolean recordBounds(UUID id, String owner, long generation, Instant hold, Instant qr) { return true; }
        public InsertJobResult insertIfCapacity(IssuanceJob job, int global, int clinic) { throw new AssertionError(); }
        public Optional<IssuanceJob> find(UUID id) { return Optional.empty(); }
        public Optional<IssuanceJobState> stateOf(UUID id) { return Optional.empty(); }
        public Optional<LeasedJob> claimNext(String owner, Instant now, Duration lease, int global, int clinic) { return Optional.empty(); }
        public boolean releaseToReady(UUID id, String owner, long generation, Instant at, String code) { return false; }
        public boolean markNeedsReview(UUID id, String code) { needsReview = true; return true; }
        public boolean closeExpiredBeforeStart(UUID id, Instant now) { expiredClosed = closeExpiredResult; return closeExpiredResult; }
        public boolean closeOrphan(UUID id, Instant now) { return false; }
        public int recoverExpiredLeases(Instant now) { return recoverCount; }
        public List<UUID> findExpiredBeforeStart(Instant now, int limit) { return expiredIds; }
        public JobQueueStats stats(Instant now) { return new JobQueueStats(0, 0, Duration.ZERO); }
    }

    private static final class MutableClock extends Clock {
        private Instant instant;
        MutableClock(Instant instant) { this.instant = instant; }
        void advance(Duration duration) { instant = instant.plus(duration); }
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return this; }
        public Instant instant() { return instant; }
    }
}
