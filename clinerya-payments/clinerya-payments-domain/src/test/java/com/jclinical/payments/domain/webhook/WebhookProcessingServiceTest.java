package com.jclinical.payments.domain.webhook;

import com.jclinical.payments.domain.agenda.HoldReadPort;
import com.jclinical.payments.domain.agenda.HoldStatus;
import com.jclinical.payments.domain.agenda.HoldView;
import com.jclinical.payments.domain.conflict.HardConflictService;
import com.jclinical.payments.domain.events.DeterministicIds;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.FraudAssessmentRequested;
import com.jclinical.payments.domain.intent.IntentSnapshot;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.ledger.PaymentTransaction;
import com.jclinical.payments.domain.ledger.TransactionClass;
import com.jclinical.payments.domain.review.ReviewCaseType;
import com.jclinical.payments.domain.testsupport.Fixtures;
import com.jclinical.payments.domain.testsupport.WebhookWorld;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static com.jclinical.payments.domain.intent.PaymentIntentStatus.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * B8 (CLINYA-67): vincula la bandeja con el intent, registra el pago por B14, avanza a RISK_PENDING y encola la
 * evaluación POST_WEBHOOK, todo en una transacción (D-5). Doble en memoria con rollback real.
 */
class WebhookProcessingServiceTest {

    private static final Instant NOW = Fixtures.EXPIRES_AT.minusSeconds(30 * 60);
    private static final Instant PAID_AT = Fixtures.EXPIRES_AT.minusSeconds(60);
    private static final UUID OTHER_INTENT = UUID.fromString("10000000-0000-0000-0000-0000000000ff");
    private static final int MAX_ATTEMPTS = 3;

    private WebhookWorld world;
    private HoldReadPort holds;
    private WebhookProcessingService service;

    @BeforeEach
    void setUp() {
        world = new WebhookWorld();
        holds = holdId -> new HoldView(holdId, HoldStatus.ACTIVE, Fixtures.EXPIRES_AT);
        service = build(holds);
    }

    private WebhookProcessingService build(HoldReadPort holdPort) {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        AtomicInteger sequence = new AtomicInteger();
        HardConflictService conflicts = new HardConflictService(world, world, world, holdPort, world, clock,
                () -> new UUID(0L, sequence.incrementAndGet()));
        return new WebhookProcessingService(world, world, world, conflicts, world, world, holdPort, world, world,
                clock, MAX_ATTEMPTS);
    }

    private static PendingWebhook webhook(String webhookId, String transactionId, String chargeId, UUID intentRef,
                                          Long amount, Instant paidAt) {
        return new PendingWebhook(webhookId, "codi.qr.payment_received", transactionId, chargeId, intentRef, amount,
                paidAt, NOW.minusSeconds(5));
    }

    private static PendingWebhook validWebhook() {
        return webhook("msg_1", "tx_1", Fixtures.CHARGE, null, Fixtures.AMOUNT, PAID_AT);
    }

    private WebhookWorld.Row row(String webhookId) {
        return world.inbox.get(webhookId);
    }

    // ------------------------------------------------------------------ camino feliz

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void aWebhookFromAnotherClinicCannotSettleOrBindTheIntentAndTheBatchContinues(boolean byReference) {
        UUID otherClinic = UUID.fromString("20000000-0000-0000-0000-000000000002");
        IntentSnapshot foreign = new IntentSnapshot(OTHER_INTENT, otherClinic, UUID.randomUUID(), 1, Fixtures.HOLD,
                byReference ? UNKNOWN : ISSUED, byReference ? null : "chg_foreign", Fixtures.AMOUNT,
                "MXN", Fixtures.EXPIRES_AT, null, null, null, null);
        world.put(foreign);
        world.put(Fixtures.intent(ISSUED));
        world.add(new PendingWebhook("msg_foreign", "codi.qr.payment_received", "tx_foreign", "chg_foreign",
                byReference ? OTHER_INTENT : null, Fixtures.AMOUNT, PAID_AT, NOW.minusSeconds(10), Fixtures.CLINIC));
        world.add(new PendingWebhook("msg_1", "codi.qr.payment_received", "tx_1", Fixtures.CHARGE, null,
                Fixtures.AMOUNT, PAID_AT, NOW.minusSeconds(5), Fixtures.CLINIC));

        DispatchReport report = service.processPending(10);

        assertEquals(1, report.failed());
        assertEquals(1, report.advanced());
        assertEquals("FAILED", row("msg_foreign").status);
        assertEquals("CLINIC_MISMATCH", row("msg_foreign").lastError);
        assertEquals(1, row("msg_foreign").attempts);
        assertNull(row("msg_foreign").intentId);
        assertEquals(foreign, world.intents.get(OTHER_INTENT));
        assertFalse(world.ledger.containsKey("tx_foreign"));
        assertEquals(1, world.requested.size());
        assertEquals(Fixtures.INTENT, world.requested.getFirst().paymentIntentId());
        assertEquals("PROCESSED", row("msg_1").status);
    }

    @Test
    void aSettledWebhookLinksTheIntentRecordsThePaymentMovesToRiskPendingAndRequestsTheAssessment() {
        world.put(Fixtures.intent(ISSUED));
        world.add(validWebhook());

        DispatchReport report = service.processPending(10);

        assertEquals(1, report.advanced());
        assertEquals(RISK_PENDING, world.intents.get(Fixtures.INTENT).status());
        assertEquals("PROCESSED", row("msg_1").status);
        assertEquals(Fixtures.INTENT, row("msg_1").intentId);
        PaymentTransaction ledgerRow = world.ledger.get("tx_1");
        assertEquals(TransactionClass.PRIMARY, ledgerRow.transactionClass());
        assertEquals(Fixtures.AMOUNT, ledgerRow.amountCents());
        assertEquals("MXN", ledgerRow.currency());
        assertEquals(PAID_AT, ledgerRow.paidAt());
        assertEquals(1, world.requested.size());
    }

    @Test
    void theRequestedEventCarriesExactlyWhatTheContractNeedsAndNoPersonalData() {
        world.put(Fixtures.intent(ISSUED));
        world.add(validWebhook());

        service.processPending(10);

        FraudAssessmentRequested event = world.requested.get(0);
        assertEquals("1.0", event.schemaVersion());
        assertEquals("POST_WEBHOOK", event.stage());
        assertEquals(DeterministicIds.requestedEventId(Fixtures.INTENT, "tx_1"), event.eventId());
        assertEquals(OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC), event.occurredAt());
        assertEquals(Fixtures.CLINIC, event.clinicId());
        assertEquals(Fixtures.INTENT, event.paymentIntentId());
        assertEquals("tx_1", event.peyTransactionId());
        assertEquals("msg_1", event.webhookId());
        assertEquals(FraudAssessmentPort.Channel.QR, event.channel());
        assertEquals(Fixtures.AMOUNT, event.expectedAmountCents());
        assertEquals(Fixtures.AMOUNT, event.paidAmountCents());
        assertEquals("MXN", event.currency());
        assertEquals(FraudAssessmentPort.IntentStatus.ISSUED, event.intentStatusAtWebhook());
        assertEquals(OffsetDateTime.ofInstant(Fixtures.EXPIRES_AT, ZoneOffset.UTC), event.intentExpiresAt());
        assertEquals(OffsetDateTime.ofInstant(PAID_AT, ZoneOffset.UTC), event.paidAt());
        assertTrue(event.holdStillValid());
        assertEquals(world.context.patientHmac(), event.patientHmac());
        assertEquals(world.context.signals(), event.signals());
    }

    @Test
    void holdStillValidIsFalseWhenTheHoldIsGoneOrTheIntentHasNone() {
        service = build(holdId -> new HoldView(holdId, HoldStatus.RELEASED, null));
        world.put(Fixtures.intent(ISSUED));
        world.add(validWebhook());
        service.processPending(10);
        assertFalse(world.requested.get(0).holdStillValid());

        WebhookWorld other = new WebhookWorld();
        world = other;
        service = build(holds);
        world.put(new IntentSnapshot(Fixtures.INTENT, Fixtures.CLINIC, Fixtures.REQUEST, 1, null, ISSUED,
                Fixtures.CHARGE, Fixtures.AMOUNT, "MXN", Fixtures.EXPIRES_AT, null, null, null, null));
        world.add(validWebhook());
        service.processPending(10);
        assertFalse(world.requested.get(0).holdStillValid());
    }

    @Test
    void anExpiredIntentWithAPunctualPaymentStillAdvancesAndTheEventSaysEXPIRED() {
        world.put(Fixtures.intent(EXPIRED));
        world.add(validWebhook());

        service.processPending(10);

        assertEquals(RISK_PENDING, world.intents.get(Fixtures.INTENT).status());
        assertEquals(FraudAssessmentPort.IntentStatus.EXPIRED, world.requested.get(0).intentStatusAtWebhook());
    }

    // ------------------------------------------------------------------ UNKNOWN: enlace por intentId

    @Test
    void anUnknownIntentWithoutChargeIdIsLinkedByTheIntentIdOfTheMetadata() {
        world.put(unknownWithoutCharge());
        world.add(webhook("msg_1", "tx_1", "qr_new", Fixtures.INTENT, Fixtures.AMOUNT, PAID_AT));

        service.processPending(10);

        IntentSnapshot intent = world.intents.get(Fixtures.INTENT);
        assertEquals("qr_new", intent.chargeId());
        assertEquals(RISK_PENDING, intent.status());
        assertEquals(Fixtures.INTENT, row("msg_1").intentId);
        FraudAssessmentRequested event = world.requested.get(0);
        // UNKNOWN no existe en el contrato antifraude: el cobro existe, se informa como ISSUED.
        assertEquals(FraudAssessmentPort.IntentStatus.ISSUED, event.intentStatusAtWebhook());
        // Sin expires_at en el intent no se inventa vigencia: se usa paidAt (no es tardío).
        assertEquals(event.paidAt(), event.intentExpiresAt());
    }

    @Test
    void theChargeIdWinsOverTheMetadataAndAnInconsistentMetadataIsAPermanentFailure() {
        world.put(Fixtures.intent(ISSUED));
        world.put(Fixtures.intent(ISSUED).withId(OTHER_INTENT).withChargeId("chg_other"));
        world.add(webhook("msg_1", "tx_1", Fixtures.CHARGE, OTHER_INTENT, Fixtures.AMOUNT, PAID_AT));

        DispatchReport report = service.processPending(10);

        assertEquals(1, report.failed());
        assertEquals("FAILED", row("msg_1").status);
        assertEquals("INTENT_REF_MISMATCH", row("msg_1").lastError);
        assertEquals(ISSUED, world.intents.get(Fixtures.INTENT).status());
        assertTrue(world.ledger.isEmpty());
        assertTrue(world.requested.isEmpty());
    }

    @Test
    void anIntentThatAlreadyHasAnotherChargeIsNeverRebound() {
        world.put(Fixtures.intent(UNKNOWN));
        world.add(webhook("msg_1", "tx_1", "qr_other", Fixtures.INTENT, Fixtures.AMOUNT, PAID_AT));

        service.processPending(10);

        assertEquals("FAILED", row("msg_1").status);
        assertEquals("CHARGE_MISMATCH", row("msg_1").lastError);
        assertEquals(Fixtures.CHARGE, world.intents.get(Fixtures.INTENT).chargeId());
        assertTrue(world.ledger.isEmpty());
    }

    // ------------------------------------------------------------------ esperas

    @ParameterizedTest
    @EnumSource(value = PaymentIntentStatus.class, names = {"ASSESSING", "ISSUING"})
    void aWebhookBeforeTheChargeExistsIsLeftReceivedWithoutCountingAnAttempt(PaymentIntentStatus status) {
        world.put(Fixtures.intent(status));
        world.add(validWebhook());

        DispatchReport report = service.processPending(10);

        assertEquals(1, report.deferred());
        assertEquals("RECEIVED", row("msg_1").status);
        assertEquals(0, row("msg_1").attempts);
        assertEquals(status, world.intents.get(Fixtures.INTENT).status());
        assertTrue(world.ledger.isEmpty());
        assertTrue(world.requested.isEmpty());
    }

    @Test
    void aWebhookForAnUnknownChargeStaysReceivedAndBecomesFailedAfterTheMaximumAttempts() {
        world.add(webhook("msg_1", "tx_1", "nobody", null, Fixtures.AMOUNT, PAID_AT));

        for (int pass = 1; pass < MAX_ATTEMPTS; pass++) {
            service.processPending(10);
            assertEquals("RECEIVED", row("msg_1").status);
            assertEquals(pass, row("msg_1").attempts);
        }
        service.processPending(10);

        assertEquals("FAILED", row("msg_1").status);
        assertEquals("NO_INTENT", row("msg_1").lastError);
        assertTrue(world.ledger.isEmpty());
    }

    @Test
    void oneStubbornRowDoesNotStarveTheRowsBehindIt() {
        world.put(Fixtures.intent(ISSUED));
        world.add(webhook("msg_0", "tx_0", "nobody", null, Fixtures.AMOUNT, PAID_AT));
        world.add(validWebhook());

        DispatchReport report = service.processPending(10);

        assertEquals(1, report.advanced());
        assertEquals("PROCESSED", row("msg_1").status);
        assertEquals("RECEIVED", row("msg_0").status);
    }

    // ------------------------------------------------------------------ dinero que no es PAID automático

    @Test
    void aDifferentAmountGoesToReviewWithTheMoneyInTheLedgerAndNeverRequestsAssessment() {
        world.put(Fixtures.intent(ISSUED));
        world.add(webhook("msg_1", "tx_1", Fixtures.CHARGE, null, Fixtures.AMOUNT - 1, PAID_AT));

        service.processPending(10);

        assertEquals(REVIEW_REQUIRED, world.intents.get(Fixtures.INTENT).status());
        assertEquals(TransactionClass.PRIMARY, world.ledger.get("tx_1").transactionClass());
        assertEquals(ReviewCaseType.AMOUNT_MISMATCH, world.casesOf(Fixtures.INTENT).get(0).type());
        assertEquals("PROCESSED", row("msg_1").status);
        assertTrue(world.requested.isEmpty());
        assertEquals(1, world.suspended.size());
        assertEquals("AMOUNT_MISMATCH", world.suspended.get(0).reason());
    }

    @Test
    void anUnknownAmountNeverBecomesPaidItGoesToReviewWithoutInventingALedgerRow() {
        world.put(Fixtures.intent(ISSUED));
        world.add(webhook("msg_1", "tx_1", Fixtures.CHARGE, null, null, PAID_AT));

        service.processPending(10);

        IntentSnapshot intent = world.intents.get(Fixtures.INTENT);
        assertEquals(REVIEW_REQUIRED, intent.status());
        assertEquals("AMOUNT_UNKNOWN", intent.failureReason());
        assertTrue(world.ledger.isEmpty());
        assertTrue(world.requested.isEmpty());
        assertEquals("PROCESSED", row("msg_1").status);
        assertEquals("AMOUNT_UNKNOWN", world.suspended.get(0).reason());
    }

    @Test
    void anUnknownPaidAtGoesToReviewToo() {
        world.put(Fixtures.intent(ISSUED));
        world.add(webhook("msg_1", "tx_1", Fixtures.CHARGE, null, Fixtures.AMOUNT, null));

        service.processPending(10);

        assertEquals(REVIEW_REQUIRED, world.intents.get(Fixtures.INTENT).status());
        assertEquals("PAID_AT_UNKNOWN", world.intents.get(Fixtures.INTENT).failureReason());
        assertTrue(world.ledger.isEmpty());
        assertTrue(world.requested.isEmpty());
    }

    @ParameterizedTest
    @EnumSource(value = PaymentIntentStatus.class, names = {"PAID", "REVIEW_REQUIRED", "CLOSED", "ISSUE_FAILED"})
    void anUnrecordablePaymentOnAnIntentThatCannotMoveIsKeptFailedForManualAttention(PaymentIntentStatus status) {
        world.put(Fixtures.intent(status));
        world.add(webhook("msg_1", "tx_1", Fixtures.CHARGE, null, null, PAID_AT));

        service.processPending(10);

        assertEquals("FAILED", row("msg_1").status);
        assertEquals("AMOUNT_UNKNOWN", row("msg_1").lastError);
        assertEquals(status, world.intents.get(Fixtures.INTENT).status());
        assertTrue(world.ledger.isEmpty());
    }

    @Test
    void aLatePaymentIsRecordedAsLateAndNeverAdvancesNorConfirms() {
        world.put(Fixtures.intent(ISSUED));
        world.add(webhook("msg_1", "tx_1", Fixtures.CHARGE, null, Fixtures.AMOUNT, Fixtures.EXPIRES_AT.plusSeconds(1)));

        service.processPending(10);

        assertEquals(TransactionClass.LATE, world.ledger.get("tx_1").transactionClass());
        assertNotEquals(RISK_PENDING, world.intents.get(Fixtures.INTENT).status());
        assertTrue(world.requested.isEmpty());
        assertEquals("PROCESSED", row("msg_1").status);
    }

    @ParameterizedTest
    @EnumSource(value = PaymentIntentStatus.class, names = {"CANCELLED", "ISSUE_FAILED", "CLOSED"})
    void aPaymentOnAnIntentThatNoLongerExpectsOneIsKeptForReviewNotLostNorConfirmed(PaymentIntentStatus status) {
        world.put(Fixtures.intent(status));
        world.add(validWebhook());

        service.processPending(10);

        assertEquals(TransactionClass.LATE, world.ledger.get("tx_1").transactionClass());
        assertEquals(1, world.casesOf(Fixtures.INTENT).size());
        assertEquals(status, world.intents.get(Fixtures.INTENT).status());
        assertTrue(world.requested.isEmpty());
        assertEquals("PROCESSED", row("msg_1").status);
    }

    @Test
    void aSecondTransactionOfTheSameChargeIsADuplicateAndDoesNotRequestAnotherAssessment() {
        world.put(Fixtures.intent(ISSUED));
        world.add(validWebhook());
        world.add(webhook("msg_2", "tx_2", Fixtures.CHARGE, null, Fixtures.AMOUNT, PAID_AT.plusSeconds(5)));

        service.processPending(10);

        assertEquals(TransactionClass.PRIMARY, world.ledger.get("tx_1").transactionClass());
        assertEquals(TransactionClass.DUPLICATE, world.ledger.get("tx_2").transactionClass());
        assertEquals(RISK_PENDING, world.intents.get(Fixtures.INTENT).status());
        assertEquals(1, world.requested.size());
        assertEquals("PROCESSED", row("msg_2").status);
    }

    // ------------------------------------------------------------------ idempotencia

    @Test
    void replayingTheDispatcherDoesNotDuplicateAnyEffect() {
        world.put(Fixtures.intent(ISSUED));
        world.add(validWebhook());

        service.processPending(10);
        DispatchReport again = service.processPending(10);

        assertEquals(0, again.processed());
        assertEquals(1, world.requested.size());
        assertEquals(1, world.ledger.size());
        assertEquals(RISK_PENDING, world.intents.get(Fixtures.INTENT).status());
    }

    @Test
    void theSameTransactionUnderANewWebhookIdIsAReNotificationAndLeavesNothingNew() {
        world.put(Fixtures.intent(ISSUED));
        world.add(validWebhook());
        service.processPending(10);

        world.add(webhook("msg_9", "tx_1", Fixtures.CHARGE, null, Fixtures.AMOUNT, PAID_AT));
        service.processPending(10);

        assertEquals(1, world.requested.size());
        assertEquals(1, world.ledger.size());
        assertEquals("PROCESSED", row("msg_9").status);
    }

    // ------------------------------------------------------------------ atomicidad (D-5)

    @ParameterizedTest
    @EnumSource(Boom.class)
    void aFailureHalfwayThroughLeavesNothingPersistedExceptTheAttemptCounter(Boom boom) {
        world.put(Fixtures.intent(ISSUED));
        world.add(validWebhook());
        IntentSnapshot before = world.intents.get(Fixtures.INTENT);
        boom.arm(world);

        DispatchReport report = service.processPending(10);

        assertEquals(1, report.failed());
        assertEquals(before, world.intents.get(Fixtures.INTENT));
        assertTrue(world.ledger.isEmpty(), "ledger");
        assertTrue(world.cases.isEmpty(), "casos");
        assertTrue(world.requested.isEmpty(), "outbox");
        assertEquals("RECEIVED", row("msg_1").status);
        assertNull(row("msg_1").intentId);
        assertEquals(1, row("msg_1").attempts);
        assertEquals("IllegalStateException", row("msg_1").lastError);
    }

    enum Boom {
        LEDGER_APPEND { void arm(WebhookWorld w) { w.beforeAppend = Boom::explode; } },
        STATE_CAS { void arm(WebhookWorld w) { w.beforeCas = Boom::explode; } },
        OUTBOX_REQUESTED { void arm(WebhookWorld w) { w.beforeRequested = Boom::explode; } },
        MARK_PROCESSED { void arm(WebhookWorld w) { w.beforeMarkProcessed = Boom::explode; } };

        abstract void arm(WebhookWorld world);

        static void explode() {
            throw new IllegalStateException("falla a la mitad");
        }
    }

    @Test
    void afterTheFailureClearsTheNextPassCompletesExactlyOnce() {
        world.put(Fixtures.intent(ISSUED));
        world.add(validWebhook());
        AtomicInteger calls = new AtomicInteger();
        world.beforeRequested = () -> {
            if (calls.getAndIncrement() == 0) {
                Boom.explode();
            }
        };

        service.processPending(10);
        service.processPending(10);

        assertEquals(1, world.requested.size());
        assertEquals(1, world.ledger.size());
        assertEquals(RISK_PENDING, world.intents.get(Fixtures.INTENT).status());
        assertEquals("PROCESSED", row("msg_1").status);
        assertEquals(1, row("msg_1").attempts);
    }

    @Test
    void repeatedTechnicalFailuresEndInFailedSoOperationsSeeIt() {
        world.put(Fixtures.intent(ISSUED));
        world.add(validWebhook());
        world.beforeRequested = Boom::explode;

        for (int pass = 0; pass < MAX_ATTEMPTS; pass++) {
            service.processPending(10);
        }

        assertEquals("FAILED", row("msg_1").status);
        assertEquals(MAX_ATTEMPTS, row("msg_1").attempts);
        assertEquals(ISSUED, world.intents.get(Fixtures.INTENT).status());
    }

    @Test
    void aLostCompareAndSetRollsEverythingBackInsteadOfOverwritingTheNewState() {
        world.put(Fixtures.intent(ISSUED));
        world.add(validWebhook());
        world.beforeCas = () -> world.intents.put(Fixtures.INTENT, Fixtures.intent(CANCELLED));

        service.processPending(10);

        assertTrue(world.ledger.isEmpty());
        assertTrue(world.requested.isEmpty());
        assertEquals("RECEIVED", row("msg_1").status);
        assertEquals("ConcurrentIntentChangeException", row("msg_1").lastError);
    }

    // ------------------------------------------------------------------ lotes y límites

    @Test
    void processPendingHonoursTheBatchLimit() {
        world.put(Fixtures.intent(ISSUED));
        world.add(webhook("msg_a", "tx_a", "nobody", null, Fixtures.AMOUNT, PAID_AT));
        world.add(webhook("msg_b", "tx_b", "nobody2", null, Fixtures.AMOUNT, PAID_AT));
        world.add(webhook("msg_c", "tx_c", "nobody3", null, Fixtures.AMOUNT, PAID_AT));

        DispatchReport report = service.processPending(2);

        assertEquals(2, report.processed());
    }

    @Test
    void theCurrencyIsMxnOnlyForCodiEventsAndOtherwiseUnknown() {
        assertEquals("MXN", webhook("m", "t", "c", null, 1L, PAID_AT).currency());
        assertNull(new PendingWebhook("m", "bank-account.updated", "t", "c", null, 1L, PAID_AT, NOW).currency());
        assertNull(new PendingWebhook("m", null, "t", "c", null, 1L, PAID_AT, NOW).currency());
    }

    @Test
    void aSettledEventWithoutAKnownCurrencyIsAnUnrecordablePayment() {
        world.put(Fixtures.intent(ISSUED));
        world.add(new PendingWebhook("msg_x", "pay.done", "tx_x", Fixtures.CHARGE, null, Fixtures.AMOUNT, PAID_AT, NOW));

        service.processPending(10);

        assertEquals(REVIEW_REQUIRED, world.intents.get(Fixtures.INTENT).status());
        assertEquals("CURRENCY_UNKNOWN", world.intents.get(Fixtures.INTENT).failureReason());
        assertTrue(world.ledger.isEmpty());
    }

    private static IntentSnapshot unknownWithoutCharge() {
        return new IntentSnapshot(Fixtures.INTENT, Fixtures.CLINIC, Fixtures.REQUEST, 1, Fixtures.HOLD, UNKNOWN, null,
                Fixtures.AMOUNT, "MXN", null, null, null, null, null);
    }
}
