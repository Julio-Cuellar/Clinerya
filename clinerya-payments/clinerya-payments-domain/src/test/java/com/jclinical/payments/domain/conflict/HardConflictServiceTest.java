package com.jclinical.payments.domain.conflict;

import com.jclinical.payments.domain.agenda.HoldReadPort;
import com.jclinical.payments.domain.agenda.HoldStatus;
import com.jclinical.payments.domain.agenda.HoldView;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.ledger.LedgerImmutableFieldMismatchException;
import com.jclinical.payments.domain.ledger.LedgerSource;
import com.jclinical.payments.domain.ledger.PaymentTransaction;
import com.jclinical.payments.domain.ledger.TransactionClass;
import com.jclinical.payments.domain.review.ReviewCase;
import com.jclinical.payments.domain.review.ReviewCaseStatus;
import com.jclinical.payments.domain.review.ReviewCaseType;
import com.jclinical.payments.domain.testsupport.InMemoryPaymentsStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static com.jclinical.payments.domain.intent.PaymentIntentStatus.*;
import static com.jclinical.payments.domain.testsupport.Fixtures.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B14: conflictos duros sobre el ledger. Cada prueba parte de un intent en un estado y de un pago
 * observado, y afirma ledger, caso y estado resultantes (plan v4.19 §4, E2, E3, F-09).
 */
class HardConflictServiceTest {

    private final InMemoryPaymentsStore store = new InMemoryPaymentsStore();
    private HoldView hold = new HoldView(HOLD, HoldStatus.ACTIVE, NOW.plusSeconds(600));
    private final HoldReadPort holds = id -> hold;
    private final AtomicInteger ids = new AtomicInteger();
    private HardConflictService service;

    @BeforeEach
    void setUp() {
        service = new HardConflictService(store, store, store, holds, store,
                Clock.fixed(NOW, ZoneOffset.UTC),
                () -> new UUID(0, ids.incrementAndGet()));
    }

    // ---- camino feliz y re-notificación (F-09) ----

    @Test
    void theFirstValidPaymentIsPrimaryWithoutCaseAndLeavesTheTransitionToTheWebhookProcessor() {
        store.put(intent(ISSUED));

        ConflictResult result = service.record(payment("tx_1"));

        assertEquals(ConflictResult.Outcome.RECORDED, result.outcome());
        assertEquals(TransactionClass.PRIMARY, result.transactionClass());
        assertTrue(result.eligibleForRiskAssessment());
        assertNull(result.caseType());
        assertFalse(result.movedToReview());
        assertEquals(ISSUED, store.intents.get(INTENT).status());
        assertEquals(1, store.ledger.size());
        assertTrue(store.cases.isEmpty());
    }

    @Test
    void aRenotificationOfTheSameTransactionIsIgnoredAndDoesNotOpenADuplicateCase() {
        store.put(intent(ISSUED));
        service.record(payment("tx_1"));
        store.put(store.intents.get(INTENT).withStatus(RISK_PENDING));

        ConflictResult again = service.record(payment("tx_1"));

        assertEquals(ConflictResult.Outcome.ALREADY_RECORDED, again.outcome());
        assertEquals(TransactionClass.PRIMARY, again.transactionClass());
        assertEquals(1, store.ledger.size());
        assertTrue(store.cases.isEmpty());
        assertFalse(again.eligibleForRiskAssessment());
    }

    @Test
    void aReplayOfAPrimaryNotYetAdvancedStillReportsItAsEligible() {
        store.put(intent(ISSUED));
        service.record(payment("tx_1"));

        assertTrue(service.record(payment("tx_1")).eligibleForRiskAssessment());
    }

    @Test
    void theSameTransactionWithDifferentImmutableFieldsFailsExplicitlyAndChangesNothing() {
        store.put(intent(ISSUED));
        service.record(payment("tx_1"));
        PaymentObservation tampered = new PaymentObservation(INTENT, "tx_1", CHARGE, AMOUNT + 1, "MXN",
                EXPIRES_AT.minusSeconds(60), LedgerSource.WEBHOOK);

        LedgerImmutableFieldMismatchException error = assertThrows(LedgerImmutableFieldMismatchException.class,
                () -> service.record(tampered));

        assertEquals(List.of("amountCents"), error.fields());
        assertEquals(1, store.ledger.size());
        assertEquals(AMOUNT, store.ledger.get("tx_1").amountCents());
    }

    // ---- segundo pago (E2): ledger + caso, sin cambio de estado ----

    @ParameterizedTest
    @EnumSource(value = PaymentIntentStatus.class, names = {"RISK_PENDING", "PAID", "REVIEW_REQUIRED"})
    void aSecondPaymentWithAnotherTransactionIdIsADuplicateCaseAndNeverChangesTheState(PaymentIntentStatus status) {
        store.put(intent(ISSUED));
        service.record(payment("tx_1"));
        store.put(store.intents.get(INTENT).withStatus(status));

        ConflictResult second = service.record(payment("tx_2"));

        assertEquals(TransactionClass.DUPLICATE, second.transactionClass());
        assertEquals(ReviewCaseType.DUPLICATE, second.caseType());
        assertFalse(second.movedToReview());
        assertFalse(second.eligibleForRiskAssessment());
        assertEquals(status, store.intents.get(INTENT).status());
        ReviewCase opened = store.findByTransaction("tx_2").get(0);
        assertEquals(ReviewCaseStatus.OPEN, opened.status());
        assertEquals(INTENT, opened.intentId());
        assertEquals(TransactionClass.PRIMARY, store.ledger.get("tx_1").transactionClass());
        assertTrue(store.findByTransaction("tx_1").isEmpty(), "la primaria no recibe caso");
    }

    @Test
    void theDuplicateCaseIsUniquePerTransactionEvenIfTheSecondPaymentIsReplayed() {
        store.put(intent(ISSUED));
        service.record(payment("tx_1"));
        service.record(payment("tx_2"));
        ConflictResult replay = service.record(payment("tx_2"));

        assertEquals(ConflictResult.Outcome.ALREADY_RECORDED, replay.outcome());
        assertEquals(1, store.findByTransaction("tx_2").size());
        assertEquals(2, store.ledger.size());
        assertEquals(1, store.caseLog.size());
    }

    @Test
    void whenTheRivalPrimaryWinsTheRaceTheLoserIsReclassifiedAsDuplicate() {
        store.put(intent(ISSUED));
        store.beforeAppend = () -> store.ledger.put("tx_rival", new PaymentTransaction("tx_rival", INTENT, CLINIC,
                CHARGE, AMOUNT, "MXN", EXPIRES_AT.minusSeconds(90), TransactionClass.PRIMARY, LedgerSource.WEBHOOK));

        ConflictResult loser = service.record(payment("tx_2"));

        assertEquals(TransactionClass.DUPLICATE, loser.transactionClass());
        assertEquals(ReviewCaseType.DUPLICATE, loser.caseType());
        assertEquals(TransactionClass.DUPLICATE, store.ledger.get("tx_2").transactionClass());
        assertEquals(1, store.ledger.values().stream().filter(t -> t.transactionClass() == TransactionClass.PRIMARY).count());
    }

    @Test
    void aPrimaryKnownOnlyThroughTheIntentColumnsStillMakesTheOtherTransactionADuplicate() {
        store.put(intentWithPrimaryColumns(RISK_PENDING, "tx_1"));

        ConflictResult other = service.record(payment("tx_2"));
        assertEquals(TransactionClass.DUPLICATE, other.transactionClass());
        assertEquals(ReviewCaseType.DUPLICATE, other.caseType());
    }

    @Test
    void theColumnPrimaryItselfIsRecordedAsPrimaryWithoutACase() {
        store.put(intentWithPrimaryColumns(RISK_PENDING, "tx_1"));

        ConflictResult same = service.record(payment("tx_1"));

        assertEquals(TransactionClass.PRIMARY, same.transactionClass());
        assertNull(same.caseType());
        assertTrue(store.cases.isEmpty());
    }

    @Test
    void paidColumnsWithoutATransactionIdAreTreatedConservativelyAsAnUnknownPrimary() {
        store.put(intent(PAID).withPayment(null, AMOUNT, EXPIRES_AT.minusSeconds(60)));

        ConflictResult other = service.record(payment("tx_9"));

        assertEquals(TransactionClass.DUPLICATE, other.transactionClass());
    }

    // ---- pago tardío / elegibilidad por paidAt (E3) ----

    @Test
    void aPaymentExactlyAtTheExpiryInstantIsStillEligible() {
        store.put(intent(EXPIRED));

        ConflictResult result = service.record(paymentAt("tx_1", EXPIRES_AT));

        assertEquals(TransactionClass.PRIMARY, result.transactionClass());
        assertTrue(result.eligibleForRiskAssessment());
        assertTrue(store.cases.isEmpty());
    }

    @Test
    void aPaymentOneSecondAfterTheExpiryIsLateAndSendsTheIntentToReview() {
        store.put(intent(EXPIRED));

        ConflictResult result = service.record(paymentAt("tx_1", EXPIRES_AT.plusSeconds(1)));

        assertEquals(TransactionClass.LATE, result.transactionClass());
        assertEquals(ReviewCaseType.LATE, result.caseType());
        assertTrue(result.movedToReview());
        assertFalse(result.eligibleForRiskAssessment());
        assertEquals(REVIEW_REQUIRED, store.intents.get(INTENT).status());
        assertEquals("LATE", store.intents.get(INTENT).failureReason());
    }

    @Test
    void aLatePaymentWhoseHoldWasLostOpensSlotLostInsteadOfLate() {
        store.put(intent(EXPIRED));
        hold = new HoldView(HOLD, HoldStatus.RELEASED, null);

        ConflictResult result = service.record(paymentAt("tx_1", EXPIRES_AT.plusSeconds(1)));

        assertEquals(TransactionClass.LATE, result.transactionClass());
        assertEquals(ReviewCaseType.SLOT_LOST, result.caseType());
        assertEquals(REVIEW_REQUIRED, store.intents.get(INTENT).status());
        assertEquals("SLOT_LOST", store.intents.get(INTENT).failureReason());
    }

    @ParameterizedTest
    @EnumSource(value = HoldStatus.class, names = {"RELEASED", "CONSUMED", "MISSING"})
    void aHoldThatIsNoLongerHeldCountsAsLost(HoldStatus status) {
        store.put(intent(EXPIRED));
        hold = new HoldView(HOLD, status, null);

        assertEquals(ReviewCaseType.SLOT_LOST, service.record(paymentAt("tx_1", EXPIRES_AT.plusSeconds(5))).caseType());
    }

    @Test
    void anActiveButAlreadyExpiredHoldAlsoCountsAsLost() {
        store.put(intent(EXPIRED));
        hold = new HoldView(HOLD, HoldStatus.ACTIVE, NOW);

        assertEquals(ReviewCaseType.SLOT_LOST, service.record(paymentAt("tx_1", EXPIRES_AT.plusSeconds(5))).caseType());
    }

    @Test
    void whenAgendaCannotAnswerTheCaseStaysLateInsteadOfGuessingSlotLost() {
        store.put(intent(EXPIRED));
        hold = new HoldView(HOLD, HoldStatus.UNKNOWN, null);

        assertEquals(ReviewCaseType.LATE, service.record(paymentAt("tx_1", EXPIRES_AT.plusSeconds(5))).caseType());
    }

    @Test
    void anIntentWithoutHoldIdIsTreatedAsHoldLost() {
        store.put(intent(EXPIRED).withHoldId(null));

        assertEquals(ReviewCaseType.SLOT_LOST, service.record(paymentAt("tx_1", EXPIRES_AT.plusSeconds(5))).caseType());
    }

    @Test
    void aLatePaymentOnAnIssuedIntentNotYetExpiredByTheJobGoesToReviewToo() {
        store.put(intent(ISSUED));

        ConflictResult result = service.record(paymentAt("tx_1", EXPIRES_AT.plusSeconds(1)));

        assertEquals(TransactionClass.LATE, result.transactionClass());
        assertEquals(REVIEW_REQUIRED, store.intents.get(INTENT).status());
    }

    // ---- estados que ya no cobran ----

    @Test
    void aPaymentOnACancelledIntentIsLateCancelledWhateverItsPaidAtAndDoesNotChangeTheState() {
        for (Instant paidAt : List.of(EXPIRES_AT.minusSeconds(600), EXPIRES_AT.plusSeconds(600))) {
            InMemoryPaymentsStore s = new InMemoryPaymentsStore();
            s.put(intent(CANCELLED));
            HardConflictService svc = new HardConflictService(s, s, s, holds, s, Clock.fixed(NOW, ZoneOffset.UTC),
                    UUID::randomUUID);

            ConflictResult result = svc.record(paymentAt("tx_1", paidAt));

            assertEquals(TransactionClass.LATE, result.transactionClass());
            assertEquals(ReviewCaseType.LATE_CANCELLED, result.caseType());
            assertFalse(result.movedToReview());
            assertEquals(CANCELLED, s.intents.get(INTENT).status());
        }
    }

    @ParameterizedTest
    @EnumSource(value = PaymentIntentStatus.class, names = {"ISSUE_FAILED", "CLOSED"})
    void aPaymentOnAnIntentThatIsNoLongerLiveIsLateWithACaseAndTheStateIsTerminal(PaymentIntentStatus status) {
        store.put(intent(status));

        ConflictResult result = service.record(payment("tx_1"));

        assertEquals(TransactionClass.LATE, result.transactionClass());
        assertEquals(ReviewCaseType.LATE, result.caseType());
        assertEquals(status, store.intents.get(INTENT).status());
    }

    @ParameterizedTest
    @EnumSource(value = PaymentIntentStatus.class, names = {"ASSESSING", "ISSUING"})
    void aPaymentBeforeTheChargeExistsCannotBeAppliedAndLeavesNoTrace(PaymentIntentStatus status) {
        store.put(intent(status));

        assertThrows(PaymentNotApplicableException.class, () -> service.record(payment("tx_1")));

        assertTrue(store.ledger.isEmpty());
        assertTrue(store.cases.isEmpty());
    }

    // ---- monto o moneda distintos ----

    @Test
    void aWrongAmountIsStillMoneyReceivedAndGoesToReviewWithAnAmountMismatchCase() {
        store.put(intent(ISSUED));
        PaymentObservation lessMoney = new PaymentObservation(INTENT, "tx_1", CHARGE, AMOUNT - 1, "MXN",
                EXPIRES_AT.minusSeconds(60), LedgerSource.WEBHOOK);

        ConflictResult result = service.record(lessMoney);

        assertEquals(TransactionClass.PRIMARY, result.transactionClass());
        assertEquals(ReviewCaseType.AMOUNT_MISMATCH, result.caseType());
        assertTrue(result.movedToReview());
        assertFalse(result.eligibleForRiskAssessment());
        assertEquals(REVIEW_REQUIRED, store.intents.get(INTENT).status());
        assertEquals(AMOUNT - 1, store.ledger.get("tx_1").amountCents());
        assertEquals("AMOUNT_MISMATCH", store.intents.get(INTENT).failureReason());
    }

    @Test
    void aDifferentCurrencyIsAnAmountMismatchToo() {
        store.put(intent(ISSUED));
        PaymentObservation usd = new PaymentObservation(INTENT, "tx_1", CHARGE, AMOUNT, "USD",
                EXPIRES_AT.minusSeconds(60), LedgerSource.WEBHOOK);

        assertEquals(ReviewCaseType.AMOUNT_MISMATCH, service.record(usd).caseType());
    }

    // ---- entradas inconsistentes ----

    @Test
    void aPaymentForAnotherChargeIsRejectedBeforeTouchingAnything() {
        store.put(intent(ISSUED));
        PaymentObservation other = new PaymentObservation(INTENT, "tx_1", "chg_other", AMOUNT, "MXN",
                EXPIRES_AT.minusSeconds(60), LedgerSource.WEBHOOK);

        assertThrows(PaymentObservationMismatchException.class, () -> service.record(other));
        assertTrue(store.ledger.isEmpty());
    }

    @Test
    void anUnknownIntentIsAnExplicitError() {
        assertThrows(IntentNotFoundException.class, () -> service.record(payment("tx_1")));
    }

    @Test
    void observationsRejectMalformedValues() {
        assertThrows(IllegalArgumentException.class, () -> new PaymentObservation(INTENT, " ", CHARGE, 1, "MXN", NOW, LedgerSource.WEBHOOK));
        assertThrows(IllegalArgumentException.class, () -> new PaymentObservation(INTENT, "t", CHARGE, -1, "MXN", NOW, LedgerSource.WEBHOOK));
        assertThrows(IllegalArgumentException.class, () -> new PaymentObservation(INTENT, "t", CHARGE, 1, "mx", NOW, LedgerSource.WEBHOOK));
        assertThrows(NullPointerException.class, () -> new PaymentObservation(INTENT, "t", CHARGE, 1, "MXN", null, LedgerSource.WEBHOOK));
        assertThrows(IllegalArgumentException.class, () -> new PaymentObservation(INTENT, "t", " ", 1, "MXN", NOW, LedgerSource.WEBHOOK));
    }

    // ---- atomicidad ----

    @Test
    void ifTheReviewTransitionLosesTheRaceEverythingRollsBack() {
        store.put(intent(EXPIRED));
        store.beforeCas = () -> store.put(store.intents.get(INTENT).withStatus(CLOSED));

        assertThrows(ConcurrentIntentChangeException.class,
                () -> service.record(paymentAt("tx_1", EXPIRES_AT.plusSeconds(1))));

        assertTrue(store.ledger.isEmpty());
        assertTrue(store.cases.isEmpty());
    }

    @Test
    void ifTheIntentIsAlreadyInReviewTheLostRaceIsHarmless() {
        store.put(intent(EXPIRED));
        store.beforeCas = () -> store.put(store.intents.get(INTENT).withStatus(REVIEW_REQUIRED));

        ConflictResult result = service.record(paymentAt("tx_1", EXPIRES_AT.plusSeconds(1)));

        assertEquals(TransactionClass.LATE, result.transactionClass());
        assertEquals(REVIEW_REQUIRED, store.intents.get(INTENT).status());
    }

    // ---- propiedades de orden e idempotencia ----

    @Test
    void whicheverTransactionArrivesFirstExactlyOneIsPrimaryAndTheOtherADuplicateWithOneCase() {
        for (List<String> order : List.of(List.of("tx_1", "tx_2"), List.of("tx_2", "tx_1"))) {
            InMemoryPaymentsStore s = new InMemoryPaymentsStore();
            s.put(intent(ISSUED));
            HardConflictService svc = new HardConflictService(s, s, s, holds, s, Clock.fixed(NOW, ZoneOffset.UTC),
                    UUID::randomUUID);
            order.forEach(tx -> svc.record(payment(tx)));

            assertEquals(order.get(0), s.findPrimary(INTENT).orElseThrow().transactionId());
            assertEquals(1, s.cases.size());
            assertEquals(ReviewCaseType.DUPLICATE, s.cases.values().iterator().next().type());
            assertEquals(order.get(1), s.cases.values().iterator().next().transactionId());
        }
    }

    @Test
    void processingTheSameStreamTwiceLeavesTheSameLedgerAndCases() {
        store.put(intent(ISSUED));
        List<PaymentObservation> stream = new ArrayList<>(List.of(
                payment("tx_1"), payment("tx_2"), paymentAt("tx_3", EXPIRES_AT.plusSeconds(10)), payment("tx_1")));
        stream.forEach(service::record);
        var ledgerAfterOnce = List.copyOf(store.ledger.values());
        int casesAfterOnce = store.cases.size();
        int logAfterOnce = store.caseLog.size();

        stream.forEach(service::record);

        assertEquals(ledgerAfterOnce, List.copyOf(store.ledger.values()));
        assertEquals(casesAfterOnce, store.cases.size());
        assertEquals(logAfterOnce, store.caseLog.size());
    }

    @Test
    void aReplayOfALateTransactionDoesNotRecomputeItsCaseTypeFromTheCurrentHold() {
        store.put(intent(EXPIRED));
        service.record(paymentAt("tx_1", EXPIRES_AT.plusSeconds(1)));
        hold = new HoldView(HOLD, HoldStatus.RELEASED, null);

        service.record(paymentAt("tx_1", EXPIRES_AT.plusSeconds(1)));

        assertEquals(1, store.findByTransaction("tx_1").size());
        assertEquals(ReviewCaseType.LATE, store.findByTransaction("tx_1").get(0).type());
    }

    // ---- notificación de casos nuevos (puerto de B11) ----

    @Test
    void everyNewCaseIsNotifiedOnceAndAReplayNeverNotifiesAgain() {
        com.jclinical.payments.domain.testsupport.RecordingNotifications notifications =
                new com.jclinical.payments.domain.testsupport.RecordingNotifications();
        HardConflictService notifying = new HardConflictService(store, store, store, holds, store, notifications,
                Clock.fixed(NOW, ZoneOffset.UTC), () -> new UUID(0, ids.incrementAndGet()));
        store.put(intent(ISSUED));

        notifying.record(payment("tx_1"));
        assertTrue(notifications.sent.isEmpty(), "la primaria limpia no abre caso");
        notifying.record(payment("tx_2"));
        notifying.record(payment("tx_2"));

        assertEquals(1, notifications.sent.size());
        assertEquals(ReviewCaseType.DUPLICATE, notifications.sent.get(0).type());
        assertEquals(CLINIC, notifications.sent.get(0).clinicId());
    }
}
