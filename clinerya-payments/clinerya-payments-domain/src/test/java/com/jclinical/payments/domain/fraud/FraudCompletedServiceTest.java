package com.jclinical.payments.domain.fraud;

import com.jclinical.payments.domain.conflict.ConcurrentIntentChangeException;
import com.jclinical.payments.domain.conflict.IntentNotFoundException;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.Decision;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.FraudAssessmentCompleted;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.PostReason;
import com.jclinical.payments.domain.intent.IntentSnapshot;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.ledger.LedgerSource;
import com.jclinical.payments.domain.ledger.PaymentTransaction;
import com.jclinical.payments.domain.ledger.TransactionClass;
import com.jclinical.payments.domain.review.ConfirmedPayment;
import com.jclinical.payments.domain.testsupport.Fixtures;
import com.jclinical.payments.domain.testsupport.WebhookWorld;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static com.jclinical.payments.domain.intent.PaymentIntentStatus.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * B9 (CLINYA-68): consume {@code completed} del antifraude y mueve el intent a PAID o REVIEW_REQUIRED. No escribe
 * el ledger (B14). Doble en memoria con rollback real.
 */
class FraudCompletedServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-14T15:35:10Z");
    private static final Instant PAID_AT = Fixtures.EXPIRES_AT.minusSeconds(60);
    private static final UUID CORRELATION = UUID.fromString("aaaa1111-1111-4111-8111-111111111102");

    private WebhookWorld world;
    private FraudCompletedService service;

    @BeforeEach
    void setUp() {
        world = new WebhookWorld();
        service = new FraudCompletedService(world, world, world, world, world, world, world);
    }

    private void riskPendingWithPrimary() {
        world.put(Fixtures.intent(RISK_PENDING));
        world.ledger.put("tx_1", primary(Fixtures.AMOUNT, "MXN", Fixtures.CHARGE));
    }

    private static PaymentTransaction primary(long amount, String currency, String charge) {
        return new PaymentTransaction("tx_1", Fixtures.INTENT, Fixtures.CLINIC, charge, amount, currency, PAID_AT,
                TransactionClass.PRIMARY, LedgerSource.WEBHOOK);
    }

    private static FraudAssessmentCompleted completed(Decision decision) {
        return completed(decision, CORRELATION, Fixtures.CLINIC);
    }

    private static FraudAssessmentCompleted completed(Decision decision, UUID correlation, UUID clinic) {
        List<PostReason> reasons = decision == Decision.ALLOW ? List.of() : List.of(PostReason.LATE_PAYMENT_AFTER_EXPIRY);
        int score = decision == Decision.ALLOW ? 0 : decision == Decision.REVIEW ? 55 : 100;
        return new FraudAssessmentCompleted("1.0", FraudContractIds.postWebhookCompletedEventId(correlation),
                correlation, Fixtures.INTENT, clinic, "POST_WEBHOOK", decision, score, "v1.0.0", reasons,
                OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC));
    }

    // ------------------------------------------------------------------ ALLOW

    @Test
    void allowOnRiskPendingMovesToPaidPersistsThePrimaryChargeAndConfirmsOnce() {
        riskPendingWithPrimary();

        FraudCompletedService.Outcome outcome = service.onCompleted(completed(Decision.ALLOW));

        assertEquals(FraudCompletedService.Outcome.PAID, outcome);
        IntentSnapshot intent = world.intents.get(Fixtures.INTENT);
        assertEquals(PAID, intent.status());
        assertEquals("tx_1", intent.primaryTransactionId());
        assertEquals(Fixtures.AMOUNT, intent.paidAmountCents());
        assertEquals(PAID_AT, intent.paidAt());
        assertEquals(1, world.reviews.size());
        assertEquals(1, world.confirmed.size());
        assertEquals(new ConfirmedPayment(Fixtures.INTENT, Fixtures.CLINIC, Fixtures.REQUEST, Fixtures.HOLD, 1,
                Fixtures.AMOUNT, "MXN", PAID_AT, "tx_1", false), world.confirmed.get(0));
    }

    @Test
    void b9NeverWritesTheLedger() {
        riskPendingWithPrimary();
        PaymentTransaction before = world.ledger.get("tx_1");

        service.onCompleted(completed(Decision.ALLOW));

        assertEquals(1, world.ledger.size());
        assertSame(before, world.ledger.get("tx_1"));
        assertEquals(0, world.appendCalls);
    }

    @Test
    void aRepeatedCompletedProducesNoSecondEffect() {
        riskPendingWithPrimary();
        service.onCompleted(completed(Decision.ALLOW));

        FraudCompletedService.Outcome again = service.onCompleted(completed(Decision.ALLOW));

        assertEquals(FraudCompletedService.Outcome.ALREADY_PROCESSED, again);
        assertEquals(1, world.confirmed.size());
        assertEquals(1, world.reviews.size());
        assertEquals(PAID, world.intents.get(Fixtures.INTENT).status());
    }

    @Test
    void anotherCompletedForAnIntentThatIsAlreadyPaidChangesNothingAndNeverConfirmsAgain() {
        riskPendingWithPrimary();
        service.onCompleted(completed(Decision.ALLOW));

        FraudCompletedService.Outcome other = service.onCompleted(completed(Decision.ALLOW,
                UUID.fromString("bbbb1111-1111-4111-8111-111111111102"), Fixtures.CLINIC));

        assertEquals(FraudCompletedService.Outcome.NO_CHANGE, other);
        assertEquals(1, world.confirmed.size());
        assertEquals(2, world.reviews.size());
        assertEquals(PAID, world.intents.get(Fixtures.INTENT).status());
    }

    @ParameterizedTest
    @EnumSource(value = PaymentIntentStatus.class,
            names = {"ISSUED", "EXPIRED", "CANCELLED", "REVIEW_REQUIRED", "CLOSED", "ISSUE_FAILED", "UNKNOWN"})
    void anAllowOnAnIntentThatIsNotWaitingForItNeverConfirmsAutomatically(PaymentIntentStatus status) {
        world.put(Fixtures.intent(status));
        world.ledger.put("tx_1", primary(Fixtures.AMOUNT, "MXN", Fixtures.CHARGE));

        FraudCompletedService.Outcome outcome = service.onCompleted(completed(Decision.ALLOW));

        assertEquals(FraudCompletedService.Outcome.NO_CHANGE, outcome);
        assertEquals(status, world.intents.get(Fixtures.INTENT).status());
        assertTrue(world.confirmed.isEmpty());
        assertEquals(1, world.reviews.size());
    }

    // ------------------------------------------------------------------ revalidación (nunca PAID sin pago exacto)

    @Test
    void allowWithoutAPrimaryTransactionInTheLedgerGoesToReviewNotPaid() {
        world.put(Fixtures.intent(RISK_PENDING));

        FraudCompletedService.Outcome outcome = service.onCompleted(completed(Decision.ALLOW));

        assertEquals(FraudCompletedService.Outcome.REVIEW_REQUIRED, outcome);
        assertEquals(REVIEW_REQUIRED, world.intents.get(Fixtures.INTENT).status());
        assertEquals("NO_PRIMARY_TRANSACTION", world.intents.get(Fixtures.INTENT).failureReason());
        assertTrue(world.confirmed.isEmpty());
        assertEquals("NO_PRIMARY_TRANSACTION", world.suspended.get(0).reason());
    }

    @Test
    void allowWhenTheRecordedAmountDiffersFromTheExpectedGoesToReviewNotPaid() {
        world.put(Fixtures.intent(RISK_PENDING));
        world.ledger.put("tx_1", primary(Fixtures.AMOUNT - 1, "MXN", Fixtures.CHARGE));

        service.onCompleted(completed(Decision.ALLOW));

        IntentSnapshot intent = world.intents.get(Fixtures.INTENT);
        assertEquals(REVIEW_REQUIRED, intent.status());
        assertEquals("AMOUNT_MISMATCH", intent.failureReason());
        assertEquals(Fixtures.AMOUNT - 1, intent.paidAmountCents());
        assertTrue(world.confirmed.isEmpty());
    }

    @Test
    void allowWithADifferentChargeOrCurrencyInTheLedgerGoesToReview() {
        world.put(Fixtures.intent(RISK_PENDING));
        world.ledger.put("tx_1", primary(Fixtures.AMOUNT, "USD", Fixtures.CHARGE));
        service.onCompleted(completed(Decision.ALLOW));
        assertEquals(REVIEW_REQUIRED, world.intents.get(Fixtures.INTENT).status());
        assertTrue(world.confirmed.isEmpty());

        world = new WebhookWorld();
        service = new FraudCompletedService(world, world, world, world, world, world, world);
        world.put(Fixtures.intent(RISK_PENDING));
        world.ledger.put("tx_1", primary(Fixtures.AMOUNT, "MXN", "chg_other"));
        service.onCompleted(completed(Decision.ALLOW));
        assertEquals(REVIEW_REQUIRED, world.intents.get(Fixtures.INTENT).status());
        assertTrue(world.confirmed.isEmpty());
    }

    // ------------------------------------------------------------------ REVIEW / BLOCK

    @Test
    void reviewMovesToReviewRequiredWithTheReasonAndSuspendsWithoutConfirming() {
        riskPendingWithPrimary();

        FraudCompletedService.Outcome outcome = service.onCompleted(completed(Decision.REVIEW));

        assertEquals(FraudCompletedService.Outcome.REVIEW_REQUIRED, outcome);
        IntentSnapshot intent = world.intents.get(Fixtures.INTENT);
        assertEquals(REVIEW_REQUIRED, intent.status());
        assertEquals("FRAUD_REVIEW", intent.failureReason());
        assertEquals(Fixtures.AMOUNT, intent.paidAmountCents());
        assertEquals("tx_1", intent.primaryTransactionId());
        assertTrue(world.confirmed.isEmpty());
        assertEquals(1, world.suspended.size());
        assertEquals("FRAUD_REVIEW", world.suspended.get(0).reason());
        assertEquals(Fixtures.REQUEST, world.suspended.get(0).requestId());
        assertEquals(1, world.suspended.get(0).attemptNumber());
    }

    @Test
    void blockMovesToReviewRequiredWithFraudBlock() {
        riskPendingWithPrimary();

        service.onCompleted(completed(Decision.BLOCK));

        assertEquals("FRAUD_BLOCK", world.intents.get(Fixtures.INTENT).failureReason());
        assertEquals(REVIEW_REQUIRED, world.intents.get(Fixtures.INTENT).status());
        assertTrue(world.confirmed.isEmpty());
        assertEquals("FRAUD_BLOCK", world.suspended.get(0).reason());
    }

    // ------------------------------------------------------------------ errores

    @Test
    void anUnknownIntentFailsSoTheMessageGoesToTheDeadLetterQueue() {
        assertThrows(IntentNotFoundException.class, () -> service.onCompleted(completed(Decision.ALLOW)));
        assertTrue(world.reviews.isEmpty());
    }

    @Test
    void aCompletedOfAnotherClinicIsRejectedAndLeavesNothing() {
        riskPendingWithPrimary();

        assertThrows(IllegalArgumentException.class, () -> service.onCompleted(
                completed(Decision.ALLOW, CORRELATION, UUID.fromString("20000000-0000-0000-0000-0000000000ff"))));

        assertEquals(RISK_PENDING, world.intents.get(Fixtures.INTENT).status());
        assertTrue(world.reviews.isEmpty());
        assertTrue(world.confirmed.isEmpty());
    }

    // ------------------------------------------------------------------ atomicidad

    @Test
    void ifTheConfirmedEventCannotBeQueuedNothingIsPersistedAndTheRetryConfirmsExactlyOnce() {
        riskPendingWithPrimary();
        IntentSnapshot before = world.intents.get(Fixtures.INTENT);
        world.beforeConfirmed = () -> {
            throw new IllegalStateException("outbox no disponible");
        };

        assertThrows(IllegalStateException.class, () -> service.onCompleted(completed(Decision.ALLOW)));

        assertEquals(before, world.intents.get(Fixtures.INTENT));
        assertTrue(world.reviews.isEmpty(), "la evaluación se revierte: el reintento no la verá como repetida");
        assertTrue(world.confirmed.isEmpty());

        world.beforeConfirmed = () -> { };
        assertEquals(FraudCompletedService.Outcome.PAID, service.onCompleted(completed(Decision.ALLOW)));
        assertEquals(1, world.confirmed.size());
    }

    @Test
    void aLostCompareAndSetRollsBackInsteadOfConfirming() {
        riskPendingWithPrimary();
        world.put(Fixtures.intent(RISK_PENDING));
        WebhookWorld racing = new WebhookWorld() {
            @Override
            public boolean markPaid(UUID intentId, PaymentTransaction primary) {
                return false;
            }
        };
        racing.put(Fixtures.intent(RISK_PENDING));
        racing.ledger.put("tx_1", primary(Fixtures.AMOUNT, "MXN", Fixtures.CHARGE));
        FraudCompletedService racingService = new FraudCompletedService(racing, racing, racing, racing, racing, racing,
                racing);

        assertThrows(ConcurrentIntentChangeException.class, () -> racingService.onCompleted(completed(Decision.ALLOW)));

        assertTrue(racing.confirmed.isEmpty());
        assertTrue(racing.reviews.isEmpty());
        assertEquals(RISK_PENDING, racing.intents.get(Fixtures.INTENT).status());
    }
}
