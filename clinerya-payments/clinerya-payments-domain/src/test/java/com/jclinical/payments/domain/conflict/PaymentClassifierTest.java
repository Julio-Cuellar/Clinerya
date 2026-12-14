package com.jclinical.payments.domain.conflict;

import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.intent.ReviewTrigger;
import com.jclinical.payments.domain.ledger.TransactionClass;
import com.jclinical.payments.domain.review.ReviewCaseType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static com.jclinical.payments.domain.intent.PaymentIntentStatus.*;
import static com.jclinical.payments.domain.testsupport.Fixtures.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Tabla de decisiones de {@link PaymentClassifier}: estado, puntualidad y monto → clase, caso y trigger. */
class PaymentClassifierTest {

    private record Row(PaymentIntentStatus status, boolean late, TransactionClass txClass, ReviewCaseType caseType,
                       ReviewTrigger trigger, boolean eligible) {
    }

    private static final Instant ON_TIME = EXPIRES_AT.minusSeconds(1);
    private static final Instant LATE = EXPIRES_AT.plusSeconds(1);

    private static final List<Row> TABLE = List.of(
            new Row(ISSUED, false, TransactionClass.PRIMARY, null, null, true),
            new Row(UNKNOWN, false, TransactionClass.PRIMARY, null, null, true),
            new Row(EXPIRED, false, TransactionClass.PRIMARY, null, null, true),
            new Row(RISK_PENDING, false, TransactionClass.PRIMARY, null, null, false),
            new Row(PAID, false, TransactionClass.PRIMARY, ReviewCaseType.RECONCILIATION, null, false),
            new Row(REVIEW_REQUIRED, false, TransactionClass.PRIMARY, ReviewCaseType.RECONCILIATION, null, false),
            new Row(ISSUED, true, TransactionClass.LATE, ReviewCaseType.LATE, ReviewTrigger.LATE_PAYMENT, false),
            new Row(UNKNOWN, true, TransactionClass.LATE, ReviewCaseType.LATE, ReviewTrigger.LATE_PAYMENT, false),
            new Row(EXPIRED, true, TransactionClass.LATE, ReviewCaseType.LATE, ReviewTrigger.LATE_PAYMENT, false),
            new Row(RISK_PENDING, true, TransactionClass.LATE, ReviewCaseType.LATE, ReviewTrigger.LATE_PAYMENT, false),
            new Row(PAID, true, TransactionClass.LATE, ReviewCaseType.LATE, null, false),
            new Row(REVIEW_REQUIRED, true, TransactionClass.LATE, ReviewCaseType.LATE, null, false),
            new Row(CANCELLED, false, TransactionClass.LATE, ReviewCaseType.LATE_CANCELLED, null, false),
            new Row(CANCELLED, true, TransactionClass.LATE, ReviewCaseType.LATE_CANCELLED, null, false),
            new Row(ISSUE_FAILED, false, TransactionClass.LATE, ReviewCaseType.LATE, null, false),
            new Row(CLOSED, true, TransactionClass.LATE, ReviewCaseType.LATE, null, false));

    @Test
    void everyRowOfTheDecisionTableHolds() {
        for (Row row : TABLE) {
            Classification c = PaymentClassifier.classify(intent(row.status()),
                    paymentAt("tx", row.late() ? LATE : ON_TIME), true);
            String where = row.status() + (row.late() ? " tardío" : " a tiempo");
            assertEquals(row.txClass(), c.transactionClass(), where);
            assertEquals(row.caseType(), c.caseType(), where);
            assertEquals(row.trigger(), c.reviewTrigger(), where);
            assertEquals(row.eligible(), c.eligibleForRiskAssessment(), where);
        }
    }

    @Test
    void aLostHoldTurnsEveryLateCaseOnALiveIntentIntoSlotLostWithItsOwnTrigger() {
        for (PaymentIntentStatus status : List.of(ISSUED, UNKNOWN, EXPIRED, RISK_PENDING)) {
            Classification c = PaymentClassifier.classify(intent(status), paymentAt("tx", LATE), false);
            assertEquals(ReviewCaseType.SLOT_LOST, c.caseType(), status.name());
            assertEquals(ReviewTrigger.SLOT_LOST, c.reviewTrigger(), status.name());
            assertEquals(TransactionClass.LATE, c.transactionClass(), status.name());
        }
    }

    @Test
    void theHoldDoesNotMatterForPaymentsOnCancelledOrDeadIntents() {
        assertEquals(ReviewCaseType.LATE_CANCELLED,
                PaymentClassifier.classify(intent(CANCELLED), paymentAt("tx", LATE), false).caseType());
        assertEquals(ReviewCaseType.LATE,
                PaymentClassifier.classify(intent(CLOSED), paymentAt("tx", LATE), false).caseType());
    }

    @Test
    void amountMismatchOnAnEligibleStateOverridesPunctualityOnlyWhenOnTime() {
        PaymentObservation wrong = new PaymentObservation(INTENT, "tx", CHARGE, AMOUNT + 5, "MXN", ON_TIME,
                com.jclinical.payments.domain.ledger.LedgerSource.WEBHOOK);
        Classification c = PaymentClassifier.classify(intent(UNKNOWN), wrong, true);
        assertEquals(TransactionClass.PRIMARY, c.transactionClass());
        assertEquals(ReviewCaseType.AMOUNT_MISMATCH, c.caseType());
        assertEquals(ReviewTrigger.AMOUNT_MISMATCH, c.reviewTrigger());
    }

    @Test
    void aSecondTransactionIsAlwaysADuplicateWithoutTrigger() {
        for (PaymentIntentStatus status : PaymentIntentStatus.values()) {
            if (status == ASSESSING || status == ISSUING) {
                continue;
            }
            Classification c = PaymentClassifier.classify(
                    intentWithPrimaryColumns(status, "tx_first"), paymentAt("tx_second", ON_TIME), true);
            assertEquals(TransactionClass.DUPLICATE, c.transactionClass(), status.name());
            assertEquals(ReviewCaseType.DUPLICATE, c.caseType(), status.name());
            assertEquals(null, c.reviewTrigger(), status.name());
        }
    }

    @Test
    void statesBeforeTheChargeExistsAreNotApplicable() {
        for (PaymentIntentStatus status : List.of(ASSESSING, ISSUING)) {
            assertThrows(PaymentNotApplicableException.class,
                    () -> PaymentClassifier.classify(intent(status), payment("tx"), true));
        }
    }
}
