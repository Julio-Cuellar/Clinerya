package com.jclinical.payments.domain.jobs;

import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.jobs.JobsWorld.Event;
import com.jclinical.payments.domain.pey.PeyChargeLookupResult;
import com.jclinical.payments.domain.pey.PeyChargeMode;
import com.jclinical.payments.domain.pey.PeyPayment;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static com.jclinical.payments.domain.intent.PaymentIntentStatus.ASSESSING;
import static com.jclinical.payments.domain.intent.PaymentIntentStatus.CANCELLED;
import static com.jclinical.payments.domain.intent.PaymentIntentStatus.CLOSED;
import static com.jclinical.payments.domain.intent.PaymentIntentStatus.EXPIRED;
import static com.jclinical.payments.domain.intent.PaymentIntentStatus.ISSUE_FAILED;
import static com.jclinical.payments.domain.intent.PaymentIntentStatus.ISSUED;
import static com.jclinical.payments.domain.intent.PaymentIntentStatus.ISSUING;
import static com.jclinical.payments.domain.intent.PaymentIntentStatus.REVIEW_REQUIRED;
import static com.jclinical.payments.domain.intent.PaymentIntentStatus.RISK_PENDING;
import static com.jclinical.payments.domain.intent.PaymentIntentStatus.UNKNOWN;
import static com.jclinical.payments.domain.jobs.JobsWorld.NOW;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B12 (CLINYA-78): jobs de expiracion y conciliacion del dominio, con relojes y puertos falsos. Cubre las filas de §4
 * que nombran a B12, R-04b, R-04c, E3, D-7 e I12.
 */
class PaymentJobsServiceTest {

    private final JobsWorld w = new JobsWorld();
    private final PaymentJobsService service = w.service();
    private final JobsSettings s = w.settings;

    private static final Duration SECOND = Duration.ofSeconds(1);
    private static final Duration MILLI = Duration.ofMillis(1);

    private PeyPayment payment(String transactionId) {
        return new PeyPayment(transactionId, 15_000L, NOW.minusSeconds(400));
    }

    private JobIntent issued(String chargeId, Instant expiresAt) {
        return w.intent(ISSUED, Duration.ofMinutes(20), chargeId, expiresAt);
    }

    private PaymentIntentStatus statusOf(JobIntent intent) {
        return w.status(intent.id()).status();
    }

    // ============================================================ configuracion

    @Test
    void defaultsAreSafeAndPositive() {
        assertEquals(Duration.ofSeconds(120), s.expiryGrace());
        assertEquals(Duration.ofMinutes(5), s.fraudAlertAfter());
        assertTrue(s.orphanAfter().compareTo(Duration.ofSeconds(60)) > 0);
        assertTrue(s.batchSize() >= 1);
        assertEquals("codi.qr.payment_received", s.eventTypeFor(PeyChargeMode.QR));
        assertEquals("codi.pn.payment_received", s.eventTypeFor(PeyChargeMode.PUSH));
    }

    @Test
    void settingsRejectNonPositiveWindowsAndBatches() {
        JobsSettings d = JobsSettings.defaults();
        assertThrows(IllegalArgumentException.class, () -> d.withOrphanAfter(Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> d.withOrphanAfter(Duration.ofSeconds(-1)));
        assertThrows(IllegalArgumentException.class, () -> d.withExpiryGrace(Duration.ofSeconds(-1)));
        assertThrows(IllegalArgumentException.class, () -> d.withBatchSize(0));
        assertThrows(IllegalArgumentException.class, () -> d.withLookupBatchSize(0));
        assertTrue(d.withExpiryGrace(Duration.ZERO).expiryGrace().isZero());
    }

    // ============================================================ (a) ASSESSING huerfano (R-04b)

    @Test
    void anAssessingIntentOlderThanNIsClosedAsIssueFailedAndAutomationIsToldWhy() {
        JobIntent orphan = w.intent(ASSESSING, s.orphanAfter().plus(SECOND), null, null);

        int moved = service.failOrphanAssessing();

        assertEquals(1, moved);
        assertEquals(ISSUE_FAILED, statusOf(orphan));
        assertEquals(JobReasons.ASSESSING_ORPHANED, w.store.reasons.get(orphan.id()));
        assertEquals(List.of(new Event("failed", orphan.id(), JobReasons.ASSESSING_ORPHANED)), w.events.sent);
        assertEquals(1, w.monitor.count(JobMetric.ASSESSING_FAILED));
    }

    @Test
    void orphanClosureCarriesTheCutoffAndClockToTheAtomicStoreOperation() {
        JobIntent orphan = w.intent(ASSESSING, s.orphanAfter().plus(SECOND), null, null);

        assertEquals(1, service.failOrphanAssessing());

        assertEquals(new JobsWorld.OrphanClosure(orphan.id(), ASSESSING, ISSUE_FAILED,
                JobReasons.ASSESSING_ORPHANED, JobsWorld.NOW.minus(s.orphanAfter()), JobsWorld.NOW),
                w.store.lastOrphanClosure);
    }

    @Test
    void anAssessingIntentExactlyNOldIsStillAliveAndOneMillisecondMoreIsNot() {
        JobIntent boundary = w.intent(ASSESSING, s.orphanAfter(), null, null);
        assertEquals(0, service.failOrphanAssessing());
        assertEquals(ASSESSING, statusOf(boundary));

        JobIntent over = w.intent(ASSESSING, s.orphanAfter().plus(MILLI), null, null);
        assertEquals(1, service.failOrphanAssessing());
        assertEquals(ISSUE_FAILED, statusOf(over));
        assertEquals(ASSESSING, statusOf(boundary));
    }

    @Test
    void theDomainRechecksTheAgeEvenIfTheStoreReturnsTooMuch() {
        w.store.ignoreCutoff = true;
        JobIntent young = w.intent(ASSESSING, Duration.ofSeconds(5), null, null);

        assertEquals(0, service.failOrphanAssessing());
        assertEquals(ASSESSING, statusOf(young));
        assertTrue(w.events.sent.isEmpty());
    }

    @Test
    void anAssessingCasLostToAnotherInstanceProducesNoEffects() {
        JobIntent orphan = w.intent(ASSESSING, s.orphanAfter().plus(SECOND), null, null);
        w.store.casLost.add(orphan.id());

        assertEquals(0, service.failOrphanAssessing());
        assertTrue(w.events.sent.isEmpty());
        assertEquals(0, w.monitor.count(JobMetric.ASSESSING_FAILED));
    }

    // ============================================================ (a) ISSUING huerfano

    @Test
    void anIssuingIntentOlderThanNGoesToUnknownNeverToIssueFailedOrAReissue() {
        JobIntent orphan = w.intent(ISSUING, s.orphanAfter().plus(SECOND), null, null);

        assertEquals(1, service.markOrphanIssuingUnknown());

        assertEquals(UNKNOWN, statusOf(orphan));
        assertEquals(List.of(new Event("suspended", orphan.id(), JobReasons.ISSUING_ORPHANED)), w.events.sent);
        assertTrue(w.pey.lookups.isEmpty(), "sin chargeId no hay nada que consultar y jamas se reemite");
        assertEquals(1, w.monitor.count(JobMetric.ISSUING_TO_UNKNOWN));
    }

    @Test
    void anIssuingIntentExactlyNOldIsLeftAloneAndIssuingYoungerThanNToo() {
        w.intent(ISSUING, s.orphanAfter(), null, null);
        w.intent(ISSUING, Duration.ofSeconds(3), null, null);

        assertEquals(0, service.markOrphanIssuingUnknown());
        assertTrue(w.events.sent.isEmpty());
    }

    @Test
    void anIssuingCasLostBecauseB6FinishedLateEmitsNothing() {
        JobIntent orphan = w.intent(ISSUING, s.orphanAfter().plus(SECOND), null, null);
        w.store.casLost.add(orphan.id());

        assertEquals(0, service.markOrphanIssuingUnknown());
        assertTrue(w.events.sent.isEmpty());
    }

    @Test
    void ifTheEventCannotBeWrittenTheTransitionIsRolledBack() {
        JobIntent orphan = w.intent(ISSUING, s.orphanAfter().plus(SECOND), null, null);
        w.events.failure = new IllegalStateException("outbox caido");

        assertThrows(IllegalStateException.class, service::markOrphanIssuingUnknown);

        assertEquals(ISSUING, statusOf(orphan));
    }

    // ============================================================ (b) RISK_PENDING (R-04c, D-7)

    @Test
    void riskPendingWithoutCompletedGoesToReviewWithFraudTimeoutAndASuspendedEvent() {
        JobIntent stuck = w.intent(RISK_PENDING, s.fraudTimeoutAfter().plus(SECOND), "qr_1", NOW.minusSeconds(900));

        assertEquals(1, service.timeoutRiskPending());

        assertEquals(REVIEW_REQUIRED, statusOf(stuck));
        assertEquals(JobReasons.FRAUD_TIMEOUT, w.store.reasons.get(stuck.id()));
        assertEquals(List.of(new Event("suspended", stuck.id(), JobReasons.FRAUD_TIMEOUT)), w.events.sent);
        assertEquals(1, w.monitor.count(JobMetric.FRAUD_TIMEOUT));
    }

    @Test
    void riskPendingExactlyAtTheTimeoutIsNotYetTimedOut() {
        JobIntent edge = w.intent(RISK_PENDING, s.fraudTimeoutAfter(), "qr_1", NOW.minusSeconds(900));

        assertEquals(0, service.timeoutRiskPending());
        assertEquals(RISK_PENDING, statusOf(edge));
    }

    @Test
    void riskPendingThatAlreadyResolvedBeforeTheCasIsLeftToB9() {
        JobIntent stuck = w.intent(RISK_PENDING, s.fraudTimeoutAfter().plus(SECOND), "qr_1", NOW.minusSeconds(900));
        w.store.casLost.add(stuck.id());

        assertEquals(0, service.timeoutRiskPending());
        assertTrue(w.events.sent.isEmpty());
    }

    // ============================================================ (c) ISSUED -> EXPIRED (E3, I12)

    @Test
    void anIssuedIntentIsNotExpiredUntilExpiresAtPlusGraceHasPassed() {
        JobIntent edge = issued("qr_edge", NOW.minus(s.expiryGrace()));
        JobIntent inGrace = issued("qr_grace", NOW.minus(s.expiryGrace()).plus(SECOND));
        JobIntent live = issued("qr_live", NOW.plusSeconds(60));

        assertEquals(0, service.expireIssued(), "now == expires_at + gracia todavia no vence");
        assertEquals(ISSUED, statusOf(edge));
        assertEquals(ISSUED, statusOf(inGrace));
        assertEquals(ISSUED, statusOf(live));
        assertTrue(w.pey.lookups.isEmpty());
    }

    @Test
    void oneMillisecondPastTheGraceAndWithConclusiveNoPaymentTheIntentExpires() {
        JobIntent due = issued("qr_due", NOW.minus(s.expiryGrace()).minus(MILLI));
        w.pey.found("qr_due");

        assertEquals(1, service.expireIssued());

        assertEquals(EXPIRED, statusOf(due));
        assertEquals(List.of("qr_due"), w.pey.lookups);
        assertEquals(List.of(PeyChargeMode.QR), w.pey.modes);
        assertEquals(List.of(new Event("suspended", due.id(), JobReasons.INTENT_EXPIRED)), w.events.sent);
        assertEquals(1, w.monitor.count(JobMetric.ISSUED_EXPIRED));
    }

    @Test
    void aMissingApiKeyDefersExpirationClosureAndUnknownReconciliation() {
        JobIntent issued = issued("qr_due", NOW.minusSeconds(900));
        JobIntent expired = w.intent(EXPIRED, s.closeGiveUpAfter().plus(SECOND), "qr_expired", NOW.minusSeconds(900));
        JobIntent unknown = w.intent(UNKNOWN, s.unknownReviewAfter().plus(SECOND), "qr_unknown", NOW.minusSeconds(900));
        w.clientsByClinic.clear();
        w.pey.found(issued.chargeId());
        w.pey.found(expired.chargeId());
        w.pey.found(unknown.chargeId());

        assertEquals(0, service.expireIssued());
        assertEquals(0, service.closeExpired());
        assertEquals(0, service.reconcileUnknown());

        assertEquals(ISSUED, statusOf(issued));
        assertEquals(EXPIRED, statusOf(expired));
        assertEquals(UNKNOWN, statusOf(unknown));
        assertTrue(w.pey.lookups.isEmpty());
        assertTrue(w.events.sent.isEmpty());
        assertTrue(w.store.missed.isEmpty());
    }

    @Test
    void lookupUsesTheClientOfEachIntentClinic() {
        JobIntent first = issued("qr_first", NOW.minusSeconds(900));
        w.pey.found(first.chargeId());
        UUID otherClinic = UUID.randomUUID();
        JobsWorld.FakePey otherPey = new JobsWorld.FakePey();
        w.clientsByClinic.put(otherClinic, otherPey);
        JobIntent second = new JobIntent(UUID.randomUUID(), otherClinic, UUID.randomUUID(), 1, ISSUED,
                PeyChargeMode.QR, "qr_second", NOW.minusSeconds(900), NOW.minusSeconds(1500));
        w.store.intents.put(second.id(), second);
        otherPey.found(second.chargeId());

        assertEquals(2, service.expireIssued());

        assertEquals(List.of(first.chargeId()), w.pey.lookups);
        assertEquals(List.of(second.chargeId()), otherPey.lookups);
    }

    @Test
    void getChargeIsAskedWithTheChannelTheIntentWasIssuedWith() {
        JobIntent push = new JobIntent(java.util.UUID.randomUUID(), JobsWorld.CLINIC, java.util.UUID.randomUUID(), 1,
                ISSUED, PeyChargeMode.PUSH, "tx_push", NOW.minusSeconds(900), NOW.minusSeconds(1500));
        w.store.intents.put(push.id(), push);
        w.pey.found("tx_push");

        service.expireIssued();

        assertEquals(List.of(PeyChargeMode.PUSH), w.pey.modes);
    }

    @Test
    void aPaidChargeThatTheWebhookNeverBroughtIsRecordedAndTheIntentIsNotExpired() {
        JobIntent due = issued("qr_paid", NOW.minusSeconds(900));
        w.pey.found("qr_paid", payment("tx_9"));

        assertEquals(0, service.expireIssued());

        assertEquals(ISSUED, statusOf(due));
        assertEquals(1, w.store.missed.size());
        MissedPayment m = w.store.missed.get(0);
        assertEquals(due.id(), m.intentId());
        assertEquals("qr_paid", m.chargeId());
        assertEquals("tx_9", m.transactionId());
        assertEquals(15_000L, m.amountCents());
        assertEquals(NOW.minusSeconds(400), m.paidAt());
        assertEquals("codi.qr.payment_received", m.eventType());
        assertTrue(w.events.sent.isEmpty());
        assertEquals(1, w.monitor.count(JobMetric.PAYMENTS_RECOVERED));
    }

    @Test
    void severalPaymentsOfOneChargeAreAllRecordedAndRunningAgainDoesNotDuplicateThem() {
        JobIntent due = issued("qr_multi", NOW.minusSeconds(900));
        w.pey.found("qr_multi", payment("tx_1"), payment("tx_2"));

        service.expireIssued();
        service.expireIssued();

        assertEquals(List.of("tx_1", "tx_2"), w.store.missed.stream().map(MissedPayment::transactionId).toList());
        assertEquals(ISSUED, statusOf(due));
        assertEquals(2, w.monitor.count(JobMetric.PAYMENTS_RECOVERED));
    }

    @Test
    void anInconclusiveLookupNeverClosesAndIsRetriedOnTheNextRun() {
        JobIntent due = issued("qr_slow", NOW.minusSeconds(900));

        assertEquals(0, service.expireIssued());
        assertEquals(ISSUED, statusOf(due));
        assertEquals(1, w.monitor.count(JobMetric.EXPIRY_DEFERRED));

        w.pey.found("qr_slow");
        assertEquals(1, service.expireIssued());
        assertEquals(EXPIRED, statusOf(due));
        assertEquals(2, w.pey.lookups.size());
    }

    @Test
    void aLookupThatThrowsIsTreatedAsInconclusive() {
        JobIntent due = issued("qr_boom", NOW.minusSeconds(900));
        w.pey.failure = new IllegalStateException("socket");

        assertEquals(0, service.expireIssued());
        assertEquals(ISSUED, statusOf(due));
        assertEquals(1, w.monitor.count(JobMetric.EXPIRY_DEFERRED));
    }

    @Test
    void anUnresolvedWebhookRowBlocksTheExpiryWithoutEvenCallingPey() {
        JobIntent due = issued("qr_blocked", NOW.minusSeconds(900));
        w.store.blocked.add(due.id());
        w.pey.found("qr_blocked");

        assertEquals(0, service.expireIssued());

        assertEquals(ISSUED, statusOf(due));
        assertTrue(w.pey.lookups.isEmpty());
        assertEquals(1, w.monitor.count(JobMetric.EXPIRY_BLOCKED));
    }

    @Test
    void aChargePeyDoesNotKnowIsAnAnomalyForManualReviewNeverASilentExpiry() {
        JobIntent due = issued("qr_gone", NOW.minusSeconds(900));
        w.pey.results.put("qr_gone", new PeyChargeLookupResult.ConclusiveNotFound());

        assertEquals(0, service.expireIssued());

        assertEquals(REVIEW_REQUIRED, statusOf(due));
        assertEquals(JobReasons.PEY_CHARGE_NOT_FOUND, w.store.reasons.get(due.id()));
        assertEquals(List.of(new Event("suspended", due.id(), JobReasons.PEY_CHARGE_NOT_FOUND)), w.events.sent);
        assertEquals(1, w.monitor.count(JobMetric.SENT_TO_REVIEW));
    }

    @Test
    void anIssuedIntentWithoutChargeIdGoesToReviewWithoutCallingPey() {
        JobIntent due = issued(null, NOW.minusSeconds(900));

        assertEquals(0, service.expireIssued());

        assertEquals(REVIEW_REQUIRED, statusOf(due));
        assertEquals(JobReasons.CHARGE_MISSING, w.store.reasons.get(due.id()));
        assertTrue(w.pey.lookups.isEmpty());
    }

    @Test
    void anExpiryCasLostToTheWebhookProducesNoEventAndNoMetric() {
        JobIntent due = issued("qr_race", NOW.minusSeconds(900));
        w.pey.found("qr_race");
        w.store.casLost.add(due.id());

        assertEquals(0, service.expireIssued());

        assertTrue(w.events.sent.isEmpty());
        assertEquals(0, w.monitor.count(JobMetric.ISSUED_EXPIRED));
    }

    @Test
    void theLookupBatchBoundsTheNumberOfPeyCallsPerRun() {
        JobsSettings small = s.withLookupBatchSize(2);
        for (int i = 0; i < 5; i++) {
            JobIntent due = issued("qr_" + i, NOW.minusSeconds(900 + i));
            w.pey.found(due.chargeId());
        }

        int expired = new PaymentJobsService(w.store, w.clients, w.events, w.formalCases, w.monitor, w.atomic, small,
                w.clock).expireIssued();

        assertEquals(2, expired);
        assertEquals(2, w.pey.lookups.size());
    }

    // ============================================================ EXPIRED / CANCELLED -> CLOSED

    @Test
    void anExpiredIntentWithNoPaymentAfterTheWaitIsClosedAndAutomationReceivesFailedToReleaseTheHold() {
        JobIntent expired = w.intent(EXPIRED, s.closeAfter().plus(SECOND), "qr_x", NOW.minusSeconds(900));
        w.pey.found("qr_x");

        assertEquals(1, service.closeExpired());

        assertEquals(CLOSED, statusOf(expired));
        assertEquals(JobReasons.PAYMENT_EXPIRED, w.store.reasons.get(expired.id()));
        assertEquals(List.of(new Event("failed", expired.id(), JobReasons.PAYMENT_EXPIRED)), w.events.sent);
        assertEquals(1, w.monitor.count(JobMetric.CLOSED));
    }

    @Test
    void anExpiredIntentIsNotClosedBeforeTheWaitOrBeforeTheQrCannotBePaid() {
        JobIntent tooRecent = w.intent(EXPIRED, s.closeAfter(), "qr_a", NOW.minusSeconds(900));
        JobIntent qrStillPayable = w.intent(EXPIRED, s.closeAfter().plus(SECOND), "qr_b", NOW.plusSeconds(30));
        w.pey.found("qr_a");
        w.pey.found("qr_b");

        assertEquals(0, service.closeExpired());

        assertEquals(EXPIRED, statusOf(tooRecent));
        assertEquals(EXPIRED, statusOf(qrStillPayable));
        assertTrue(w.pey.lookups.isEmpty());
    }

    @Test
    void aLatePaymentFoundWhileClosingKeepsTheIntentOpenAndGoesThroughTheWebhookPath() {
        JobIntent expired = w.intent(EXPIRED, s.closeAfter().plus(SECOND), "qr_late", NOW.minusSeconds(900));
        w.pey.found("qr_late", payment("tx_late"));

        assertEquals(0, service.closeExpired());

        assertEquals(EXPIRED, statusOf(expired));
        assertEquals(1, w.store.missed.size());
        assertTrue(w.events.sent.isEmpty());
    }

    @Test
    void closingWaitsAndRetriesOnInconclusiveAndOnlyAfterTheGiveUpWindowGoesToManualReview() {
        JobIntent fresh = w.intent(EXPIRED, s.closeAfter().plus(SECOND), "qr_i1", NOW.minusSeconds(900));
        JobIntent old = w.intent(EXPIRED, s.closeGiveUpAfter().plus(SECOND), "qr_i2", NOW.minusSeconds(900));

        assertEquals(0, service.closeExpired());

        assertEquals(EXPIRED, statusOf(fresh));
        assertEquals(REVIEW_REQUIRED, statusOf(old));
        assertEquals(JobReasons.CLOSE_INCONCLUSIVE, w.store.reasons.get(old.id()));
        assertEquals(List.of(new Event("suspended", old.id(), JobReasons.CLOSE_INCONCLUSIVE)), w.events.sent);
    }

    @Test
    void aCancelledIntentIsClosedWithItsOwnReasonUnderTheSameRules() {
        JobIntent cancelled = w.intent(CANCELLED, s.closeAfter().plus(SECOND), "qr_c", NOW.minusSeconds(900));
        w.pey.found("qr_c");

        assertEquals(1, service.closeExpired());

        assertEquals(CLOSED, statusOf(cancelled));
        assertEquals(List.of(new Event("failed", cancelled.id(), JobReasons.CHARGE_CANCELLED_UNPAID)), w.events.sent);
    }

    @Test
    void closingHonoursTheUnresolvedWebhookRowsAndAConclusive404GoesToReview() {
        JobIntent blocked = w.intent(EXPIRED, s.closeAfter().plus(SECOND), "qr_b", NOW.minusSeconds(900));
        JobIntent gone = w.intent(EXPIRED, s.closeAfter().plus(SECOND), "qr_g", NOW.minusSeconds(900));
        w.store.blocked.add(blocked.id());
        w.pey.results.put("qr_g", new PeyChargeLookupResult.ConclusiveNotFound());

        assertEquals(0, service.closeExpired());

        assertEquals(EXPIRED, statusOf(blocked));
        assertEquals(REVIEW_REQUIRED, statusOf(gone));
        assertEquals(List.of("qr_g"), w.pey.lookups);
    }

    // ============================================================ (d) UNKNOWN -> conciliacion

    @Test
    void anUnknownIntentStaysUnknownUntilTheReviewWindowPasses() {
        JobIntent waiting = w.intent(UNKNOWN, s.unknownReviewAfter(), null, null);

        assertEquals(0, service.reconcileUnknown());

        assertEquals(UNKNOWN, statusOf(waiting));
        assertTrue(w.events.sent.isEmpty());
        assertTrue(w.pey.lookups.isEmpty());
    }

    @Test
    void anUnknownIntentWithoutAChargeAfterTheWindowGoesToManualReviewNeverToExpiredNorReissued() {
        JobIntent stuck = w.intent(UNKNOWN, s.unknownReviewAfter().plus(SECOND), null, null);

        assertEquals(1, service.reconcileUnknown());

        assertEquals(REVIEW_REQUIRED, statusOf(stuck));
        assertEquals(JobReasons.UNKNOWN_UNRESOLVED, w.store.reasons.get(stuck.id()));
        assertEquals(List.of(new Event("suspended", stuck.id(), JobReasons.UNKNOWN_UNRESOLVED)), w.events.sent);
        assertTrue(w.pey.lookups.isEmpty(), "sin chargeId Pey no puede consultarse (no hay consulta por referencia)");
        assertEquals(1, w.monitor.count(JobMetric.UNKNOWN_TO_REVIEW));
    }

    @Test
    void anUnknownIntentThatB6LaterAttachedAChargeToIsLookedUpBeforeGoingToReview() {
        JobIntent withCharge = w.intent(UNKNOWN, s.unknownReviewAfter().plus(SECOND), "qr_att", NOW.plusSeconds(100));
        w.pey.found("qr_att", payment("tx_att"));

        assertEquals(0, service.reconcileUnknown());

        assertEquals(UNKNOWN, statusOf(withCharge), "el pago entra por la bandeja y B8 lo lleva a RISK_PENDING");
        assertEquals(1, w.store.missed.size());
        assertTrue(w.events.sent.isEmpty());
    }

    @Test
    void anUnknownIntentWithAChargeButNoPaymentOrAnInconclusiveLookupGoesToReviewWithoutInventingAnything() {
        JobIntent noPay = w.intent(UNKNOWN, s.unknownReviewAfter().plus(SECOND), "qr_n", NOW.plusSeconds(100));
        JobIntent unsure = w.intent(UNKNOWN, s.unknownReviewAfter().plus(SECOND), "qr_u", NOW.plusSeconds(100));
        w.pey.found("qr_n");

        assertEquals(2, service.reconcileUnknown());

        assertEquals(REVIEW_REQUIRED, statusOf(noPay));
        assertEquals(REVIEW_REQUIRED, statusOf(unsure));
    }

    @Test
    void anUnknownIntentWithUnresolvedInboxRowsIsNotSentToReview() {
        JobIntent stuck = w.intent(UNKNOWN, s.unknownReviewAfter().plus(SECOND), null, null);
        w.store.blocked.add(stuck.id());

        assertEquals(0, service.reconcileUnknown());
        assertEquals(UNKNOWN, statusOf(stuck));
    }

    // ============================================================ fronteras exactas aunque el almacen devuelva de mas

    @Test
    void everyWindowIsStrictEvenWhenTheStoreReturnsIntentsExactlyOnTheBoundary() {
        w.store.ignoreCutoff = true;
        JobIntent assessing = w.intent(ASSESSING, s.orphanAfter(), null, null);
        JobIntent issuing = w.intent(ISSUING, s.orphanAfter(), null, null);
        JobIntent risk = w.intent(RISK_PENDING, s.fraudTimeoutAfter(), "q1", NOW.minusSeconds(900));
        JobIntent expired = w.intent(EXPIRED, s.closeAfter(), "q2", NOW.minusSeconds(900));
        JobIntent unknown = w.intent(UNKNOWN, s.unknownReviewAfter(), null, null);
        JobIntent edgeIssued = issued("q3", NOW.minus(s.expiryGrace()));
        JobIntent edgeClosing = w.intent(EXPIRED, s.closeAfter().plus(SECOND), "q4", NOW.minus(s.expiryGrace()));
        w.pey.found("q2");
        w.pey.found("q3");
        w.pey.found("q4");

        JobsReport report = service.runAll();

        assertFalse(report.anyTransition());
        assertEquals(ASSESSING, statusOf(assessing));
        assertEquals(ISSUING, statusOf(issuing));
        assertEquals(RISK_PENDING, statusOf(risk));
        assertEquals(EXPIRED, statusOf(expired));
        assertEquals(UNKNOWN, statusOf(unknown));
        assertEquals(ISSUED, statusOf(edgeIssued));
        assertEquals(EXPIRED, statusOf(edgeClosing));
        assertTrue(w.pey.lookups.isEmpty());
        assertTrue(w.events.sent.isEmpty());
    }

    @Test
    void oneMillisecondPastEveryWindowActsEvenThroughTheDomainRecheck() {
        w.store.ignoreCutoff = true;
        JobIntent assessing = w.intent(ASSESSING, s.orphanAfter().plus(MILLI), null, null);
        JobIntent risk = w.intent(RISK_PENDING, s.fraudTimeoutAfter().plus(MILLI), "q1", NOW.minusSeconds(900));
        JobIntent unknown = w.intent(UNKNOWN, s.unknownReviewAfter().plus(MILLI), null, null);
        JobIntent closing = w.intent(EXPIRED, s.closeAfter().plus(MILLI), "q4", NOW.minus(s.expiryGrace()).minus(MILLI));
        w.pey.found("q4");

        service.runAll();

        assertEquals(ISSUE_FAILED, statusOf(assessing));
        assertEquals(REVIEW_REQUIRED, statusOf(risk));
        assertEquals(REVIEW_REQUIRED, statusOf(unknown));
        assertEquals(CLOSED, statusOf(closing));
    }

    // ============================================================ casos formales, snapshot y alertas

    @Test
    void formalCasesAreOpenedThroughB11AndCounted() {
        w.formalCases.created = 3;

        assertEquals(3, service.openFormalCases());

        assertEquals(1, w.formalCases.calls);
        assertEquals(3, w.monitor.count(JobMetric.CASES_CREATED));
    }

    @Test
    void theSnapshotPublishesCountsAndAgesAndAlertsOnlyWhatIsStuckBeyondItsThreshold() {
        w.store.stats.put(ISSUING, new StatusStat(2, NOW.minus(s.orphanAfter()).minusSeconds(60)));
        w.store.stats.put(RISK_PENDING, new StatusStat(1, NOW.minus(s.fraudAlertAfter()).plusSeconds(30)));
        w.store.stats.put(UNKNOWN, new StatusStat(4, NOW.minus(s.unknownAlertAfter()).minusSeconds(10)));
        w.store.stats.put(PaymentIntentStatus.PAID, new StatusStat(100, NOW.minus(Duration.ofDays(3))));

        service.publishSnapshot();

        assertEquals(4, w.monitor.lastSnapshot.size());
        assertEquals(List.of(
                "ISSUING_STUCK:2:" + (s.orphanAfter().toSeconds() + 60),
                "UNKNOWN_STUCK:4:" + (s.unknownAlertAfter().toSeconds() + 10)), w.monitor.alerts);
    }

    @Test
    void riskPendingOlderThanFiveMinutesRaisesTheD7Alert() {
        w.store.stats.put(RISK_PENDING, new StatusStat(1, NOW.minus(Duration.ofMinutes(5)).minusSeconds(1)));

        service.publishSnapshot();

        assertEquals(List.of("RISK_PENDING_STUCK:1:301"), w.monitor.alerts);
    }

    // ============================================================ runAll

    @Test
    void runAllRunsEveryStageAndReportsWhatEachOneDid() {
        w.intent(ASSESSING, s.orphanAfter().plus(SECOND), null, null);
        w.intent(ISSUING, s.orphanAfter().plus(SECOND), null, null);
        JobIntent due = issued("qr_all", NOW.minusSeconds(900));
        w.pey.found("qr_all");
        w.formalCases.created = 1;

        JobsReport report = service.runAll();

        assertEquals(1, report.assessingFailed());
        assertEquals(1, report.issuingToUnknown());
        assertEquals(1, report.issuedExpired());
        assertEquals(1, report.casesCreated());
        assertEquals(0, report.failedStages());
        assertEquals(EXPIRED, statusOf(due));
    }

    @Test
    void aStageThatBlowsUpDoesNotStopTheOthersAndIsCounted() {
        w.intent(ISSUING, s.orphanAfter().plus(SECOND), null, null);
        w.formalCases.failure = new IllegalStateException("db");

        JobsReport report = service.runAll();

        assertEquals(1, report.issuingToUnknown());
        assertEquals(1, report.failedStages());
        assertEquals(1, w.monitor.count(JobMetric.STAGE_FAILED));
    }

    @Test
    void whenTheStoreFailsEveryStageFailsButRunAllNeverThrows() {
        w.store.failOnFind = new IllegalStateException("db caida");

        JobsReport report = service.runAll();

        assertTrue(report.failedStages() >= 5);
        assertFalse(report.anyTransition());
    }

    @Test
    void aSecondRunOverTheSameDataIsANoop() {
        JobIntent orphan = w.intent(ISSUING, s.orphanAfter().plus(SECOND), null, null);
        service.runAll();
        int eventsAfterFirst = w.events.sent.size();

        JobsReport second = service.runAll();

        assertFalse(second.anyTransition());
        assertEquals(eventsAfterFirst, w.events.sent.size());
        assertEquals(UNKNOWN, statusOf(orphan));
    }
}
