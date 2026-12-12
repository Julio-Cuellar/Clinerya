package com.jclinical.payments.domain.review;

import com.jclinical.payments.domain.conflict.ConcurrentIntentChangeException;
import com.jclinical.payments.domain.conflict.IntentNotFoundException;
import com.jclinical.payments.domain.intent.IntentSnapshot;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.ledger.LedgerSource;
import com.jclinical.payments.domain.ledger.PaymentTransaction;
import com.jclinical.payments.domain.ledger.TransactionClass;
import com.jclinical.payments.domain.testsupport.InMemoryPaymentsStore;
import com.jclinical.payments.domain.testsupport.RecordingNotifications;
import com.jclinical.payments.domain.testsupport.RecordingOutbox;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Clock;
import java.time.ZoneOffset;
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

/** B11: casos de revisión, disposición contable, bitácora, override D5 y cierre sin pago. */
class ReviewCaseServiceTest {

    private static final CaseActor ADMIN = new CaseActor(UUID.fromString("70000000-0000-0000-0000-000000000001"), true);
    private static final CaseActor STAFF = new CaseActor(UUID.fromString("70000000-0000-0000-0000-000000000002"), false);
    private static final UUID OTHER_CLINIC = UUID.fromString("20000000-0000-0000-0000-0000000000ff");
    private static final String NOTE = "Verificado con el banco: el pago esta liquidado";

    private final InMemoryPaymentsStore store = new InMemoryPaymentsStore();
    private final RecordingOutbox outbox = new RecordingOutbox();
    private final RecordingNotifications notifications = new RecordingNotifications();
    private final AtomicInteger ids = new AtomicInteger();
    private ReviewCaseService service;

    @BeforeEach
    void setUp() {
        service = new ReviewCaseService(store, store, store, outbox, notifications, store,
                Clock.fixed(NOW, ZoneOffset.UTC), () -> new UUID(2, ids.incrementAndGet()));
    }

    private void primary(String id, TransactionClass cls) {
        store.ledger.put(id, new PaymentTransaction(id, INTENT, CLINIC, CHARGE, AMOUNT, "MXN",
                EXPIRES_AT.minusSeconds(60), cls, LedgerSource.WEBHOOK));
    }

    private ReviewCase openCase(String tx, ReviewCaseType type) {
        UUID id = new UUID(9, ids.incrementAndGet());
        ReviewCase c = ReviewCase.open(id, CLINIC, INTENT, tx, type, null, NOW);
        store.openIfAbsent(c, CaseLogEntry.opened(id, type, null, NOW));
        return c;
    }

    // ---- F-06: casos formales para los intents REVIEW_REQUIRED previos ----

    @ParameterizedTest
    @CsvSource(value = {
            "FRAUD_TIMEOUT,FRAUD_TIMEOUT", "RISK_REVIEW,FRAUD_REVIEW", "FRAUD_REVIEW,FRAUD_REVIEW",
            "RISK_BLOCKED,FRAUD_BLOCK", "FRAUD_BLOCK,FRAUD_BLOCK", "SLOT_LOST,SLOT_LOST",
            "AMOUNT_MISMATCH,AMOUNT_MISMATCH", "DUPLICATE,DUPLICATE", "algo raro,RECONCILIATION", "NULL,RECONCILIATION"
    }, nullValues = "NULL")
    void everyPreviousReviewRequiredIntentGetsAFormalCaseTypedByItsFailureReason(String reason, ReviewCaseType expected) {
        store.put(new IntentSnapshot(INTENT, CLINIC, REQUEST, 1, HOLD, REVIEW_REQUIRED, CHARGE, AMOUNT, "MXN",
                EXPIRES_AT, null, null, null, reason));

        assertEquals(1, service.openMissingFormalCases(100));

        ReviewCase created = store.casesOf(INTENT).get(0);
        assertEquals(expected, created.type());
        assertEquals(ReviewCaseStatus.OPEN, created.status());
        assertNull(created.transactionId(), "sin transacción conocida el caso no tiene dinero asociado");
        assertEquals(1, notifications.sent.size());
    }

    @Test
    void theFormalCaseHangsFromThePrimaryTransactionWhenThereIsOne() {
        store.put(intent(REVIEW_REQUIRED));
        primary("tx_1", TransactionClass.PRIMARY);

        service.openMissingFormalCases(100);

        assertEquals("tx_1", store.casesOf(INTENT).get(0).transactionId());
    }

    @Test
    void openingTheMissingCasesTwiceCreatesNothingTheSecondTimeAndSkipsIntentsThatAlreadyHaveOne() {
        store.put(intent(REVIEW_REQUIRED));
        assertEquals(1, service.openMissingFormalCases(100));
        assertEquals(0, service.openMissingFormalCases(100));

        assertEquals(1, store.cases.size());
        assertEquals(1, store.caseLog.size());
        assertEquals(1, notifications.sent.size());
    }

    @Test
    void theBatchLimitIsHonored() {
        for (int i = 0; i < 3; i++) {
            store.put(intent(REVIEW_REQUIRED).withId(new UUID(5, i)));
        }
        assertEquals(2, service.openMissingFormalCases(2));
        assertEquals(1, service.openMissingFormalCases(2));
    }

    @Test
    void intentsNotInReviewAreNeverGivenACase() {
        store.put(intent(PAID));
        assertEquals(0, service.openMissingFormalCases(100));
    }

    // ---- D-3: appointment.booking.failed ----

    @Test
    void slotLostAfterPaidOpensTheCaseOnThePrimaryTransactionAndSendsTheIntentToReview() {
        store.put(intent(PAID));
        primary("tx_1", TransactionClass.PRIMARY);

        BookingFailureOutcome outcome = service.onBookingFailed(new BookingFailure(INTENT, HOLD, "SLOT_LOST"));

        assertTrue(outcome.created());
        assertTrue(outcome.movedToReview());
        assertEquals(REVIEW_REQUIRED, store.intents.get(INTENT).status());
        ReviewCase opened = store.findByTransaction("tx_1").get(0);
        assertEquals(ReviewCaseType.SLOT_LOST, opened.type());
        assertEquals(1, notifications.sent.size());
    }

    @Test
    void aReplayOfBookingFailedChangesNothingAndNotifiesOnce() {
        store.put(intent(PAID));
        primary("tx_1", TransactionClass.PRIMARY);
        service.onBookingFailed(new BookingFailure(INTENT, HOLD, "SLOT_LOST"));

        BookingFailureOutcome replay = service.onBookingFailed(new BookingFailure(INTENT, HOLD, "SLOT_LOST"));

        assertFalse(replay.created());
        assertFalse(replay.movedToReview());
        assertEquals(1, store.cases.size());
        assertEquals(1, notifications.sent.size());
        assertEquals(REVIEW_REQUIRED, store.intents.get(INTENT).status());
    }

    @Test
    void anyOtherBookingFailureOpensABookingFailedCaseWithoutChangingThePaidState() {
        store.put(intent(PAID));
        primary("tx_1", TransactionClass.PRIMARY);

        BookingFailureOutcome outcome = service.onBookingFailed(new BookingFailure(INTENT, HOLD, "REQUEST_NOT_BOOKABLE"));

        assertFalse(outcome.movedToReview());
        assertEquals(PAID, store.intents.get(INTENT).status());
        assertEquals(ReviewCaseType.BOOKING_FAILED, store.findByTransaction("tx_1").get(0).type());
    }

    @ParameterizedTest
    @EnumSource(value = PaymentIntentStatus.class, names = {"REVIEW_REQUIRED", "RISK_PENDING"})
    void whenTheIntentIsNotPaidTheCaseIsOpenedButTheStateIsNotTouched(PaymentIntentStatus status) {
        store.put(intent(status));
        primary("tx_1", TransactionClass.PRIMARY);

        service.onBookingFailed(new BookingFailure(INTENT, HOLD, "SLOT_LOST"));

        assertEquals(status, store.intents.get(INTENT).status());
        assertEquals(1, store.cases.size());
    }

    @Test
    void bookingFailedForAnUnknownIntentIsAnExplicitError() {
        assertThrows(IntentNotFoundException.class,
                () -> service.onBookingFailed(new BookingFailure(INTENT, HOLD, "SLOT_LOST")));
    }

    @Test
    void ifTheReviewTransitionLosesTheRaceTheWholeOperationRollsBack() {
        store.put(intent(PAID));
        primary("tx_1", TransactionClass.PRIMARY);
        store.beforeCas = () -> store.put(store.intents.get(INTENT).withStatus(CLOSED));

        assertThrows(ConcurrentIntentChangeException.class,
                () -> service.onBookingFailed(new BookingFailure(INTENT, HOLD, "SLOT_LOST")));
        assertTrue(store.cases.isEmpty());
    }

    // ---- disposición contable ----

    @ParameterizedTest
    @EnumSource(TransactionClass.class)
    void aCaseOnAnyKindOfSettledTransactionCannotBeResolvedWithoutAnAccountingDisposition(TransactionClass cls) {
        store.put(intent(REVIEW_REQUIRED));
        primary("tx_1", cls);
        ReviewCase c = openCase("tx_1", ReviewCaseType.SLOT_LOST);

        assertThrows(DispositionRequiredException.class, () -> service.resolve(CLINIC, c.id(), ADMIN, NOTE));
        assertEquals(ReviewCaseStatus.OPEN, store.cases.get(c.id()).status());
    }

    @ParameterizedTest
    @EnumSource(AccountingDisposition.class)
    void withAnyDispositionTheCaseResolvesAndTheLogRecordsBothSteps(AccountingDisposition disposition) {
        store.put(intent(REVIEW_REQUIRED));
        primary("tx_1", TransactionClass.DUPLICATE);
        ReviewCase c = openCase("tx_1", ReviewCaseType.DUPLICATE);

        service.setDisposition(CLINIC, c.id(), ADMIN, disposition, "decidido por contabilidad");
        service.resolve(CLINIC, c.id(), ADMIN, NOTE);

        ReviewCase done = store.cases.get(c.id());
        assertEquals(ReviewCaseStatus.RESOLVED, done.status());
        assertEquals(disposition, done.disposition());
        assertEquals(NOW, done.resolvedAt());
        assertEquals(NOTE, done.resolutionNote());
        assertEquals(List.of("OPENED", "DISPOSITION_SET", "RESOLVED"),
                store.log(c.id()).stream().map(CaseLogEntry::action).toList());
        assertEquals(ADMIN.staffId(), store.log(c.id()).get(2).actorStaffId());
        assertEquals("ADMIN", store.log(c.id()).get(2).actorRole());
    }

    @Test
    void aCaseWithoutMoneyResolvesWithoutDispositionButNeverAcceptsOne() {
        store.put(intent(REVIEW_REQUIRED));
        ReviewCase c = openCase(null, ReviewCaseType.FRAUD_TIMEOUT);

        assertThrows(IllegalArgumentException.class,
                () -> service.setDisposition(CLINIC, c.id(), ADMIN, AccountingDisposition.REFUND, "x"));
        service.resolve(CLINIC, c.id(), ADMIN, NOTE);

        assertEquals(ReviewCaseStatus.RESOLVED, store.cases.get(c.id()).status());
    }

    @Test
    void onlyAdministratorsActAndOnlyOnTheirOwnClinicsCases() {
        store.put(intent(REVIEW_REQUIRED));
        primary("tx_1", TransactionClass.PRIMARY);
        ReviewCase c = openCase("tx_1", ReviewCaseType.SLOT_LOST);

        assertThrows(NotAuthorizedException.class,
                () -> service.setDisposition(CLINIC, c.id(), STAFF, AccountingDisposition.REFUND, "x"));
        assertThrows(NotAuthorizedException.class, () -> service.resolve(CLINIC, c.id(), STAFF, NOTE));
        assertThrows(CaseNotFoundException.class,
                () -> service.setDisposition(OTHER_CLINIC, c.id(), ADMIN, AccountingDisposition.REFUND, "x"));
        assertThrows(CaseNotFoundException.class, () -> service.resolve(OTHER_CLINIC, c.id(), ADMIN, NOTE));
        assertTrue(service.findCase(OTHER_CLINIC, c.id()).isEmpty());
        assertTrue(service.listOpen(OTHER_CLINIC, 10).isEmpty());
        assertEquals(1, service.listOpen(CLINIC, 10).size());
        assertEquals(1, store.log(c.id()).size());
    }

    @Test
    void aResolvedCaseIsFinalAndNotesAreMandatory() {
        store.put(intent(REVIEW_REQUIRED));
        ReviewCase c = openCase(null, ReviewCaseType.RECONCILIATION);

        assertThrows(IllegalArgumentException.class, () -> service.resolve(CLINIC, c.id(), ADMIN, "  "));
        service.resolve(CLINIC, c.id(), ADMIN, NOTE);

        assertThrows(CaseNotOpenException.class, () -> service.resolve(CLINIC, c.id(), ADMIN, NOTE));
        assertThrows(CaseNotOpenException.class,
                () -> service.setDisposition(CLINIC, c.id(), ADMIN, AccountingDisposition.MANUAL_PROCEDURE, "x"));
    }

    // ---- override D5 ----

    private ReviewCase reviewWithPrimary() {
        store.put(intent(REVIEW_REQUIRED));
        primary("tx_1", TransactionClass.PRIMARY);
        return openCase("tx_1", ReviewCaseType.SLOT_LOST);
    }

    @Test
    void theOverridePaysTheIntentOnceEmitsConfirmedAndResolvesTheCaseWithItsLog() {
        ReviewCase c = reviewWithPrimary();

        service.overrideToPaid(CLINIC, c.id(), ADMIN, NOTE);

        IntentSnapshot paid = store.intents.get(INTENT);
        assertEquals(PAID, paid.status());
        assertEquals(AMOUNT, paid.paidAmountCents());
        assertEquals(EXPIRES_AT.minusSeconds(60), paid.paidAt());
        assertEquals(1, outbox.confirmed.size());
        ConfirmedPayment event = outbox.confirmed.get(0);
        assertEquals(INTENT, event.intentId());
        assertEquals(CLINIC, event.clinicId());
        assertEquals(REQUEST, event.requestId());
        assertEquals(HOLD, event.holdId());
        assertEquals(1, event.attemptNumber());
        assertEquals(AMOUNT, event.amountCents());
        assertEquals("MXN", event.currency());
        assertEquals("tx_1", event.transactionId());
        assertTrue(event.overridden());
        ReviewCase done = store.cases.get(c.id());
        assertEquals(ReviewCaseStatus.RESOLVED, done.status());
        assertEquals(AccountingDisposition.TICKET_AND_ENTRY, done.disposition());
        assertEquals(List.of("OPENED", "OVERRIDE_PAID", "RESOLVED"),
                store.log(c.id()).stream().map(CaseLogEntry::action).toList());
        assertEquals("REVIEW_REQUIRED", store.log(c.id()).get(1).fromStatus());
        assertEquals("PAID", store.log(c.id()).get(1).toStatus());
    }

    @Test
    void theOverrideAlsoWorksWithOnlyThePaidColumnsOfTheIntent() {
        store.put(intentWithPrimaryColumns(REVIEW_REQUIRED, "tx_1"));
        ReviewCase c = openCase(null, ReviewCaseType.FRAUD_TIMEOUT);

        service.overrideToPaid(CLINIC, c.id(), ADMIN, NOTE);

        assertEquals(PAID, store.intents.get(INTENT).status());
        assertEquals(1, outbox.confirmed.size());
    }

    @Test
    void withoutASettledPaymentTheOverrideIsRefusedAndNothingChanges() {
        store.put(intent(REVIEW_REQUIRED));
        ReviewCase c = openCase(null, ReviewCaseType.FRAUD_TIMEOUT);

        OverrideRejectedException error = assertThrows(OverrideRejectedException.class,
                () -> service.overrideToPaid(CLINIC, c.id(), ADMIN, NOTE));

        assertEquals(OverrideRejectedException.Reason.NO_SETTLED_PAYMENT, error.reason());
        assertEquals(REVIEW_REQUIRED, store.intents.get(INTENT).status());
        assertTrue(outbox.confirmed.isEmpty());
        assertEquals(ReviewCaseStatus.OPEN, store.cases.get(c.id()).status());
    }

    @Test
    void aLateOnlyTransactionIsNotASettledPrimaryPayment() {
        store.put(intent(REVIEW_REQUIRED));
        primary("tx_late", TransactionClass.LATE);
        ReviewCase c = openCase("tx_late", ReviewCaseType.LATE);

        OverrideRejectedException error = assertThrows(OverrideRejectedException.class,
                () -> service.overrideToPaid(CLINIC, c.id(), ADMIN, NOTE));
        assertEquals(OverrideRejectedException.Reason.NO_SETTLED_PAYMENT, error.reason());
    }

    @ParameterizedTest
    @EnumSource(value = PaymentIntentStatus.class, names = {"PAID", "EXPIRED", "CLOSED", "RISK_PENDING"})
    void onlyAnIntentInReviewCanBeOverridden(PaymentIntentStatus status) {
        store.put(intent(status));
        primary("tx_1", TransactionClass.PRIMARY);
        ReviewCase c = openCase("tx_1", ReviewCaseType.SLOT_LOST);

        OverrideRejectedException error = assertThrows(OverrideRejectedException.class,
                () -> service.overrideToPaid(CLINIC, c.id(), ADMIN, NOTE));
        assertEquals(OverrideRejectedException.Reason.INTENT_NOT_IN_REVIEW, error.reason());
        assertTrue(outbox.confirmed.isEmpty());
    }

    @Test
    void aCaseOnADuplicateTransactionCannotConfirmTheAppointment() {
        store.put(intent(REVIEW_REQUIRED));
        primary("tx_1", TransactionClass.PRIMARY);
        primary("tx_2", TransactionClass.DUPLICATE);
        ReviewCase c = openCase("tx_2", ReviewCaseType.DUPLICATE);

        OverrideRejectedException error = assertThrows(OverrideRejectedException.class,
                () -> service.overrideToPaid(CLINIC, c.id(), ADMIN, NOTE));
        assertEquals(OverrideRejectedException.Reason.CASE_NOT_ON_PRIMARY, error.reason());
    }

    @Test
    void aDispositionThatContradictsTheOverrideBlocksIt() {
        ReviewCase c = reviewWithPrimary();
        service.setDisposition(CLINIC, c.id(), ADMIN, AccountingDisposition.REFUND, "se devolvera");

        OverrideRejectedException error = assertThrows(OverrideRejectedException.class,
                () -> service.overrideToPaid(CLINIC, c.id(), ADMIN, NOTE));
        assertEquals(OverrideRejectedException.Reason.DISPOSITION_CONFLICT, error.reason());
    }

    @Test
    void theOverrideNeedsAnAdminAMeaningfulNoteAndTheRightClinic() {
        ReviewCase c = reviewWithPrimary();

        assertThrows(NotAuthorizedException.class, () -> service.overrideToPaid(CLINIC, c.id(), STAFF, NOTE));
        assertThrows(IllegalArgumentException.class, () -> service.overrideToPaid(CLINIC, c.id(), ADMIN, "ok"));
        assertThrows(IllegalArgumentException.class, () -> service.overrideToPaid(CLINIC, c.id(), ADMIN, null));
        assertThrows(CaseNotFoundException.class, () -> service.overrideToPaid(OTHER_CLINIC, c.id(), ADMIN, NOTE));
        assertEquals(REVIEW_REQUIRED, store.intents.get(INTENT).status());
        assertTrue(outbox.confirmed.isEmpty());
    }

    @Test
    void aSecondOverrideOfTheSameCaseIsRejectedAndEmitsNothingNew() {
        ReviewCase c = reviewWithPrimary();
        service.overrideToPaid(CLINIC, c.id(), ADMIN, NOTE);

        assertThrows(CaseNotOpenException.class, () -> service.overrideToPaid(CLINIC, c.id(), ADMIN, NOTE));
        assertEquals(1, outbox.confirmed.size());
    }

    @Test
    void ifTheCompareAndSetLosesTheRaceNothingIsEmittedOrResolved() {
        ReviewCase c = reviewWithPrimary();
        store.beforeOverride = () -> store.put(store.intents.get(INTENT).withStatus(CLOSED));

        assertThrows(ConcurrentIntentChangeException.class,
                () -> service.overrideToPaid(CLINIC, c.id(), ADMIN, NOTE));

        assertTrue(outbox.confirmed.isEmpty());
        assertEquals(ReviewCaseStatus.OPEN, store.cases.get(c.id()).status());
    }

    @Test
    void ifTheOutboxFailsTheIntentDoesNotStayPaid() {
        ReviewCase c = reviewWithPrimary();
        outbox.failNext = true;

        assertThrows(IllegalStateException.class, () -> service.overrideToPaid(CLINIC, c.id(), ADMIN, NOTE));

        assertEquals(REVIEW_REQUIRED, store.intents.get(INTENT).status());
        assertEquals(ReviewCaseStatus.OPEN, store.cases.get(c.id()).status());
    }

    // ---- REVIEW_REQUIRED → CLOSED ----

    @Test
    void anIntentThatNeverSettledIsClosedOnlyWithEvidenceThatTheQrIsNoLongerCollectible() {
        store.put(intent(REVIEW_REQUIRED));
        ReviewCase c = openCase(null, ReviewCaseType.RECONCILIATION);

        assertThrows(IllegalArgumentException.class,
                () -> service.closeUnpaid(CLINIC, c.id(), ADMIN, NOTE, " ", true));
        assertThrows(IllegalArgumentException.class,
                () -> service.closeUnpaid(CLINIC, c.id(), ADMIN, NOTE, "getCharge-2026-12-14", false));
        assertEquals(REVIEW_REQUIRED, store.intents.get(INTENT).status());

        service.closeUnpaid(CLINIC, c.id(), ADMIN, NOTE, "getCharge-2026-12-14", true);

        assertEquals(CLOSED, store.intents.get(INTENT).status());
        assertEquals(ReviewCaseStatus.RESOLVED, store.cases.get(c.id()).status());
        assertEquals(List.of("OPENED", "INTENT_CLOSED", "RESOLVED"),
                store.log(c.id()).stream().map(CaseLogEntry::action).toList());
    }

    @Test
    void anIntentWithSettledMoneyCanNeverBeClosedAsUnpaid() {
        ReviewCase c = reviewWithPrimary();

        OverrideRejectedException error = assertThrows(OverrideRejectedException.class,
                () -> service.closeUnpaid(CLINIC, c.id(), ADMIN, NOTE, "evidencia", true));
        assertEquals(OverrideRejectedException.Reason.SETTLED_PAYMENT_EXISTS, error.reason());
        assertEquals(REVIEW_REQUIRED, store.intents.get(INTENT).status());
    }

    @Test
    void closingNeedsAnAdminAndTheRightClinic() {
        store.put(intent(REVIEW_REQUIRED));
        ReviewCase c = openCase(null, ReviewCaseType.RECONCILIATION);

        assertThrows(NotAuthorizedException.class, () -> service.closeUnpaid(CLINIC, c.id(), STAFF, NOTE, "e", true));
        assertThrows(CaseNotFoundException.class,
                () -> service.closeUnpaid(OTHER_CLINIC, c.id(), ADMIN, NOTE, "e", true));
    }
}
