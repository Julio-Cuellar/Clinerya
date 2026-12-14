package com.jclinical.automation.domain.payment;

import com.jclinical.automation.domain.model.AppointmentRequest;
import com.jclinical.automation.domain.model.AppointmentRequest.Status;
import com.jclinical.automation.domain.model.AppointmentRequestResolvedEvent;
import com.jclinical.automation.domain.model.AppointmentRequestResolvedEvent.Outcome;
import com.jclinical.automation.domain.payment.PaymentWorld.HoldState;
import com.jclinical.automation.domain.payment.PaymentWorld.Published;
import com.jclinical.automation.domain.service.PaymentEventService;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.core.events.PaymentCodiFailedEvent;
import com.jclinical.core.events.PaymentCodiIssuedEvent;
import com.jclinical.core.events.PaymentCodiQueuedEvent;
import com.jclinical.core.events.PaymentCodiSuspendedEvent;
import com.jclinical.core.events.PaymentRetryRejectedEvent;
import com.jclinical.core.events.PaymentRetryRequestedEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A4 (CLINYA-79): consumidores idempotentes de {@code payment.codi.issued/suspended/failed} y
 * {@code payment.retry.rejected} (I3, I6, N-18, N-27, N-28). Regla de adopcion: attemptNumber mayor adopta; igual con
 * intent nulo vincula; igual y mismo intent aplica; menor u otro intent es no-op. Todo evento aplicado deja
 * {@code payment_event_adopted = TRUE}.
 */
class PaymentEventConsumersTest {

    private PaymentWorld w;
    private PaymentEventService service;
    private AppointmentRequest request;
    private final UUID intent1 = UUID.randomUUID();
    private final UUID intent2 = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        w = new PaymentWorld();
        service = w.service;
        request = w.awaitingPayment();
    }

    private PaymentCodiIssuedEvent issued(UUID intentId, int attempt) {
        return new PaymentCodiIssuedEvent(UUID.randomUUID(), w.clinicId, request.id(), intentId, attempt,
                w.clock.instant().plus(Duration.ofMinutes(20)), w.clock.instant());
    }

    private PaymentCodiQueuedEvent queued(UUID intentId, int attempt) {
        return new PaymentCodiQueuedEvent(UUID.randomUUID(), w.clinicId, request.id(), intentId, attempt,
                w.clock.instant().plus(Duration.ofMinutes(5)), w.clock.instant());
    }

    @Test
    void queuedNotifiesOnceAndAnIssuedPhaseSuppressesLateQueuedDelivery() {
        service.onQueued(queued(intent1, 1));
        assertEquals(1, w.outbound.sent.size());
        assertEquals("Estamos generando tu QR de anticipo. Te avisaremos por aquí cuando esté listo.",
                w.outbound.sent.getFirst().reply().text());
        assertEquals(intent1, w.outbound.sent.getFirst().paymentIntentId());
        assertEquals(w.clock.instant().plus(Duration.ofMinutes(5)), w.outbound.sent.getFirst().expiresAt());
        assertEquals("PROGRESS", w.outbound.sent.getFirst().paymentMessageKind());

        service.onIssued(issued(intent1, 1));
        service.onQueued(queued(intent1, 1));

        assertEquals(1, w.outbound.sent.size(), "queued tardío no crea progreso luego de issued");
    }

    @Test
    void issuedArrivingBeforeQueuedCreatesTerminalPhaseAndSuppressesProgress() {
        service.onIssued(issued(intent1, 1));
        service.onQueued(queued(intent1, 1));

        assertTrue(w.outbound.sent.isEmpty());
        assertEquals(com.jclinical.automation.domain.model.PaymentProgressPhase.ISSUED,
                w.progress.phases.get(intent1 + ":1"));
    }

    private PaymentCodiSuspendedEvent suspended(UUID intentId, int attempt) {
        return new PaymentCodiSuspendedEvent(UUID.randomUUID(), w.clinicId, request.id(), intentId, attempt, "UNKNOWN",
                w.clock.instant());
    }

    private PaymentCodiFailedEvent failed(UUID intentId, int attempt, String reason) {
        return new PaymentCodiFailedEvent(UUID.randomUUID(), w.clinicId, request.id(), intentId, attempt, reason,
                w.clock.instant());
    }

    private PaymentRetryRejectedEvent rejected(UUID intentId, int attempt) {
        return new PaymentRetryRejectedEvent(UUID.randomUUID(), w.clinicId, request.id(), intentId, attempt,
                "LIVE_INTENT_EXISTS", w.clock.instant());
    }

    private AppointmentRequest now() {
        return w.current(request.id());
    }

    // ---- regla de adopcion (issued) -----------------------------------------------------------

    @Test
    void theFirstIssuedEventAdoptsTheIntentAndMarksTheEventAdopted() {
        service.onIssued(issued(intent1, 1));

        AppointmentRequest after = now();
        assertEquals(Status.AWAITING_PAYMENT, after.status());
        assertEquals(intent1, after.activeIntentId());
        assertEquals(1, after.activeAttempt());
        assertTrue(after.paymentEventAdopted());
        assertTrue(w.outbound.sent.isEmpty(), "issued no avisa al paciente: solo adopta");
    }

    @Test
    void aSecondEventOfTheSameIntentIsAppliedAgain() {
        service.onIssued(issued(intent1, 1));
        service.onIssued(issued(intent1, 1));

        assertEquals(2, w.requests.writes.stream().filter(write -> write.startsWith("casPayment")).count());
        assertEquals(intent1, now().activeIntentId());
    }

    @Test
    void aGreaterAttemptNumberIsAdoptedOverTheCurrentOne() {
        service.onIssued(issued(intent1, 1));

        service.onIssued(issued(intent2, 2));

        assertEquals(intent2, now().activeIntentId());
        assertEquals(2, now().activeAttempt());
    }

    @Test
    void aLowerAttemptNumberIsANoOpAndKeepsTheCurrentIntent() {
        service.onIssued(issued(intent2, 2));
        long writes = w.requests.writes.size();

        service.onIssued(issued(intent1, 1));

        assertEquals(intent2, now().activeIntentId());
        assertEquals(2, now().activeAttempt());
        assertEquals(writes, w.requests.writes.size(), "un no-op no escribe la solicitud");
    }

    @Test
    void theSameAttemptWithAnotherIntentIsANoOp() {
        service.onIssued(issued(intent1, 1));
        long writes = w.requests.writes.size();

        service.onIssued(issued(intent2, 1));

        assertEquals(intent1, now().activeIntentId());
        assertEquals(writes, w.requests.writes.size());
    }

    @Test
    void theSameAttemptWithoutAnIntentLinksTheIntent() {
        AppointmentRequest failed = request.paymentFailed(2);
        w.requests.byId.put(request.id(), failed.paymentRetry(request.holdId(), request.validUntil(), null, 3));

        service.onIssued(issued(intent1, 3));

        assertEquals(intent1, now().activeIntentId());
        assertEquals(3, now().activeAttempt());
        assertTrue(now().paymentEventAdopted());
    }

    @Test
    void anEventForAnUnknownRequestIsANoOp() {
        PaymentCodiIssuedEvent stranger = new PaymentCodiIssuedEvent(UUID.randomUUID(), w.clinicId, UUID.randomUUID(),
                intent1, 1, null, w.clock.instant());

        service.onIssued(stranger);

        assertEquals(Status.AWAITING_PAYMENT, now().status());
        assertFalse(now().paymentEventAdopted());
    }

    @Test
    void aRequestOfAnotherClinicIsNeverTouched() {
        PaymentCodiIssuedEvent otherClinic = new PaymentCodiIssuedEvent(UUID.randomUUID(), UUID.randomUUID(), request.id(),
                intent1, 1, null, w.clock.instant());

        service.onIssued(otherClinic);

        assertFalse(now().paymentEventAdopted());
    }

    @Test
    void aMalformedEventIsRejectedWithoutConsumingTheInbox() {
        PaymentCodiIssuedEvent zeroAttempt = new PaymentCodiIssuedEvent(UUID.randomUUID(), w.clinicId, request.id(), intent1, 0,
                null, w.clock.instant());
        PaymentCodiIssuedEvent noIntent = new PaymentCodiIssuedEvent(UUID.randomUUID(), w.clinicId, request.id(), null, 1,
                null, w.clock.instant());

        assertThrows(IllegalArgumentException.class, () -> service.onIssued(zeroAttempt));
        assertThrows(IllegalArgumentException.class, () -> service.onIssued(noIntent));
        assertTrue(w.inbox.consumed.isEmpty());
    }

    // ---- inbox (I6) ---------------------------------------------------------------------------

    @Test
    void aReplayOfTheSameEventIdIsANoOp() {
        PaymentCodiFailedEvent event = failed(intent1, 1, "ISSUE_FAILED");
        service.onFailed(event);
        long writes = w.requests.writes.size();
        long released = w.booking.callsStartingWith("release");

        service.onFailed(event);

        assertEquals(writes, w.requests.writes.size());
        assertEquals(released, w.booking.callsStartingWith("release"));
        assertEquals(1, w.outbound.sent.size(), "el paciente recibe un solo aviso");
    }

    @Test
    void aTechnicalFailureRollsBackTheInboxSoTheRedeliveryIsApplied() {
        PaymentCodiFailedEvent event = failed(intent1, 1, "ISSUE_FAILED");
        w.outbound.failNext = new IllegalStateException("cola caida");

        assertThrows(IllegalStateException.class, () -> w.tx(() -> service.onFailed(event)));

        assertEquals(Status.AWAITING_PAYMENT, now().status(), "la TX revirtio el CAS");
        assertEquals(HoldState.ACTIVE, w.booking.stateOf(request.holdId()), "y la liberacion del hold");
        assertFalse(w.inbox.consumed.contains(event.eventId()), "y el inbox");

        w.tx(() -> service.onFailed(event));

        assertEquals(Status.PAYMENT_FAILED, now().status());
        assertEquals(1, w.outbound.sent.size());
    }

    // ---- suspended ----------------------------------------------------------------------------

    @Test
    void suspendedOfTheFirstAttemptIsAdoptedNotifiesAndNeverReleasesTheHold() {
        assertEquals(0, request.activeAttempt());
        assertNull(request.activeIntentId());

        service.onSuspended(suspended(intent1, 1));

        AppointmentRequest after = now();
        assertEquals(Status.AWAITING_PAYMENT, after.status());
        assertTrue(after.paymentEventAdopted());
        assertEquals(intent1, after.activeIntentId());
        assertEquals(1, after.activeAttempt());
        assertEquals(HoldState.ACTIVE, w.booking.stateOf(request.holdId()));
        assertEquals(1, w.outbound.sent.size());
        assertTrue(w.outbound.sent.get(0).reply().text().toLowerCase().contains("verificando"));
        assertEquals(request.patientPhone(), w.outbound.sent.get(0).phone());
        assertEquals(intent1, w.outbound.sent.get(0).paymentIntentId());
        assertEquals(1, w.outbound.sent.get(0).paymentAttempt());
        assertEquals("NOTICE", w.outbound.sent.get(0).paymentMessageKind());
    }

    @Test
    void afterASuspendedEventTheSweepNeverReleasesTheHoldEvenMuchLater() {
        service.onSuspended(suspended(intent1, 1));
        w.clock.advance(Duration.ofHours(5));

        int expired = w.sweeper.expireOverdue();

        assertEquals(0, expired);
        assertEquals(Status.AWAITING_PAYMENT, now().status());
        assertEquals(HoldState.ACTIVE, w.booking.stateOf(request.holdId()));
    }

    @Test
    void aStaleSuspendedEventDoesNotNotify() {
        service.onIssued(issued(intent2, 2));

        service.onSuspended(suspended(intent1, 1));

        assertTrue(w.outbound.sent.isEmpty());
    }

    // ---- failed -------------------------------------------------------------------------------

    @Test
    void failedMovesToPaymentFailedRetiresTheIntentKeepsTheAttemptReleasesTheHoldAndNotifies() {
        service.onIssued(issued(intent1, 1));

        service.onFailed(failed(intent1, 1, "ISSUE_FAILED"));

        AppointmentRequest after = now();
        assertEquals(Status.PAYMENT_FAILED, after.status());
        assertNull(after.activeIntentId());
        assertEquals(1, after.activeAttempt(), "activeAttempt es monotonico");
        assertTrue(after.paymentEventAdopted());
        assertEquals(HoldState.RELEASED, w.booking.stateOf(request.holdId()));
        assertEquals(1, w.outbound.sent.size());
        assertEquals(intent1, w.outbound.sent.get(0).paymentIntentId());
        assertEquals(1, w.outbound.sent.get(0).paymentAttempt());
        assertEquals("NOTICE", w.outbound.sent.get(0).paymentMessageKind());
        assertTrue(w.booking.calls.indexOf("lock") < w.booking.calls.indexOf("release:" + request.holdId()),
                "§6.1: bloqueo del medico antes de liberar el hold");
    }

    @Test
    void failedAsTheFirstEventOfTheAttemptIsAdoptedAndApplied() {
        service.onFailed(failed(intent1, 1, "ISSUE_FAILED"));

        assertEquals(Status.PAYMENT_FAILED, now().status());
        assertEquals(1, now().activeAttempt());
    }

    @Test
    void aLateFailedOfAPreviousAttemptNeverClosesTheNewIntentNorReleasesItsHold() {
        service.onFailed(failed(intent1, 1, "ISSUE_FAILED"));
        UUID retryHold = w.booking.newActiveHold(w.clinicId, w.doctorId, PaymentWorld.SLOT_START);
        w.requests.byId.put(request.id(), now().paymentRetry(retryHold, w.clock.instant().plus(PaymentWorld.WINDOW), intent2, 2));

        service.onFailed(failed(intent1, 1, "ISSUE_FAILED"));

        assertEquals(Status.AWAITING_PAYMENT, now().status());
        assertEquals(intent2, now().activeIntentId());
        assertEquals(HoldState.ACTIVE, w.booking.stateOf(retryHold));
        assertEquals(1, w.outbound.sent.size(), "solo el aviso del primer fallo");
    }

    @Test
    void aSecondFailedEventWithANewIdWhenAlreadyFailedIsANoOp() {
        service.onFailed(failed(intent1, 1, "ISSUE_FAILED"));

        service.onFailed(failed(intent1, 1, "CLOSED"));

        assertEquals(1, w.outbound.sent.size());
        assertEquals(1, w.booking.callsStartingWith("release"));
    }

    @Test
    void failedBeforeIssuedLeavesThePaymentFailedRequestUntouchedAndRaisesNoAlert() {
        service.onFailed(failed(intent1, 1, "CLOSED"));

        service.onIssued(issued(intent1, 1));

        assertEquals(Status.PAYMENT_FAILED, now().status());
        assertNull(now().activeIntentId());
        assertTrue(w.alerts.lateIssued.isEmpty());
    }

    @Test
    void failedOfAGreaterAttemptIsAdoptedAndApplied() {
        service.onIssued(issued(intent1, 1));

        service.onFailed(failed(intent2, 3, "ISSUE_FAILED"));

        assertEquals(Status.PAYMENT_FAILED, now().status());
        assertEquals(3, now().activeAttempt());
    }

    @Test
    void requestExpiredFailedOfAttemptOneIsAdoptedByAnUnsweptAwaitingRequest() {
        UUID syntheticIntent = UUID.randomUUID();

        service.onFailed(failed(syntheticIntent, 1, PaymentCodiFailedEvent.REQUEST_EXPIRED));

        assertEquals(Status.PAYMENT_FAILED, now().status(), "permite reintento (N-27)");
        assertEquals(1, now().activeAttempt());
        assertTrue(now().paymentEventAdopted());
        assertEquals(HoldState.RELEASED, w.booking.stateOf(request.holdId()));
    }

    @Test
    void requestExpiredFailedIsANoOpWhenTheRequestWasAlreadySwept() {
        w.clock.advance(Duration.ofMinutes(40));
        assertEquals(1, w.sweeper.expireOverdue());
        assertEquals(Status.EXPIRED, now().status());
        int notifications = w.outbound.sent.size();

        service.onFailed(failed(UUID.randomUUID(), 1, PaymentCodiFailedEvent.REQUEST_EXPIRED));

        assertEquals(Status.EXPIRED, now().status());
        assertEquals(notifications, w.outbound.sent.size());
    }

    // ---- LATE_ISSUED_ON_TERMINAL_REQUEST (N-26, IT-12 (viii)) -----------------------------------

    @Test
    void issuedAfterTheSweepIsAStateNoOpButRaisesTheLateIssuedAlertWithoutPii() {
        w.clock.advance(Duration.ofMinutes(40));
        w.sweeper.expireOverdue();
        assertEquals(Status.EXPIRED, now().status());

        PaymentCodiIssuedEvent late = issued(intent1, 1);
        service.onIssued(late);

        assertEquals(Status.EXPIRED, now().status());
        assertFalse(now().paymentEventAdopted());
        assertEquals(1, w.alerts.lateIssued.size());
        PaymentWorld.LateIssued alert = w.alerts.lateIssued.get(0);
        assertEquals(request.id(), alert.requestId());
        assertEquals(intent1, alert.intentId());
        assertEquals(w.clinicId, alert.clinicId());
    }

    @Test
    void aSecondLateIssuedWithTheSameEventIdAlertsOnlyOnce() {
        w.clock.advance(Duration.ofMinutes(40));
        w.sweeper.expireOverdue();
        PaymentCodiIssuedEvent late = issued(intent1, 1);

        service.onIssued(late);
        service.onIssued(late);

        assertEquals(1, w.alerts.lateIssued.size());
    }

    // ---- payment.retry.rejected (CAS correlacionado) --------------------------------------------

    private UUID startRetryAwaiting() {
        service.onFailed(failed(intent1, 1, "ISSUE_FAILED"));
        UUID retryHold = w.booking.newActiveHold(w.clinicId, w.doctorId, PaymentWorld.SLOT_START);
        w.requests.byId.put(request.id(), now().paymentRetry(retryHold, w.clock.instant().plus(PaymentWorld.WINDOW), intent2, 2));
        return retryHold;
    }

    @Test
    void aRejectedRetryReturnsTheRequestToPaymentFailedReleasingTheNewHoldAndNotifying() {
        UUID retryHold = startRetryAwaiting();

        service.onRetryRejected(rejected(intent2, 2));

        AppointmentRequest after = now();
        assertEquals(Status.PAYMENT_FAILED, after.status());
        assertNull(after.activeIntentId());
        assertEquals(2, after.activeAttempt(), "no retrocede");
        assertTrue(after.paymentEventAdopted());
        assertEquals(HoldState.RELEASED, w.booking.stateOf(retryHold));
        assertEquals(2, w.outbound.sent.size());
    }

    @Test
    void aRejectionOfAnotherIntentOrAttemptFailsTheCorrelatedCasAndIsANoOp() {
        UUID retryHold = startRetryAwaiting();

        service.onRetryRejected(rejected(UUID.randomUUID(), 2));
        service.onRetryRejected(rejected(intent2, 3));
        service.onRetryRejected(rejected(intent2, 1));

        assertEquals(Status.AWAITING_PAYMENT, now().status());
        assertEquals(intent2, now().activeIntentId());
        assertEquals(HoldState.ACTIVE, w.booking.stateOf(retryHold));
    }

    @Test
    void aRedeliveredRejectionAfterTheCasIsANoOp() {
        startRetryAwaiting();
        PaymentRetryRejectedEvent event = rejected(intent2, 2);
        service.onRetryRejected(event);
        int notifications = w.outbound.sent.size();

        service.onRetryRejected(event);
        service.onRetryRejected(rejected(intent2, 2));

        assertEquals(notifications, w.outbound.sent.size());
        assertEquals(Status.PAYMENT_FAILED, now().status());
    }

    @Test
    void aRejectionAfterTheSweepIsANoOp() {
        startRetryAwaiting();
        w.clock.advance(Duration.ofHours(2));
        assertEquals(1, w.sweeper.expireOverdue());
        int notifications = w.outbound.sent.size();

        service.onRetryRejected(rejected(intent2, 2));

        assertEquals(Status.EXPIRED, now().status());
        assertEquals(notifications, w.outbound.sent.size());
    }

    // ---- IT-12 (v), (vii), (x): barrido contra la cadena de eventos --------------------------------

    @Test
    void theSweepDoesNotExpireAnEmissionStartedBeforeValidUntilWithinTheMaximumDeliveryDelay() {
        Instant justInsideTheMargin = request.validUntil().plus(PaymentWorld.SWEEP_MARGIN).minusSeconds(1);
        w.clock.set(justInsideTheMargin);
        assertEquals(0, w.sweeper.expireOverdue(), "dentro de valid_until + M_barrido no se barre");

        service.onIssued(issued(intent1, 1));
        w.clock.set(justInsideTheMargin.plus(Duration.ofHours(6)));

        assertEquals(0, w.sweeper.expireOverdue(), "con un evento adoptado nunca se barre");
        assertEquals(Status.AWAITING_PAYMENT, now().status());
        assertEquals(HoldState.ACTIVE, w.booking.stateOf(request.holdId()));
    }

    @Test
    void aLostRetryCommandIsSweptAfterValidUntilPlusMarginAndThePatientIsToldTheRequestExpired() {
        UUID retryHold = startRetryAwaiting();
        AppointmentRequest retrying = now();
        w.clock.set(retrying.validUntil().plus(PaymentWorld.SWEEP_MARGIN).plusSeconds(1));

        int expired = w.sweeper.expireOverdue();

        assertEquals(1, expired);
        assertEquals(Status.EXPIRED, now().status());
        assertEquals(HoldState.RELEASED, w.booking.stateOf(retryHold));
        Published resolved = w.events.byKey(DomainEventRoutingKeys.APPOINTMENT_REQUEST_RESOLVED).get(0);
        AppointmentRequestResolvedEvent event = (AppointmentRequestResolvedEvent) resolved.payload();
        assertEquals(Outcome.EXPIRED, event.outcome());
        assertEquals(PaymentWorld.DEPOSIT, event.depositCents());
    }

    @Test
    void aRetryWithIssuedAppliedAndAQrOutlivingTheWindowIsNeverSwept() {
        startRetryAwaiting();
        service.onIssued(issued(intent2, 2));
        w.clock.set(now().validUntil().plus(PaymentWorld.SWEEP_MARGIN).plus(Duration.ofHours(1)));

        assertEquals(0, w.sweeper.expireOverdue());
        assertEquals(Status.AWAITING_PAYMENT, now().status());
        assertTrue(now().paymentEventAdopted());
    }

    // ---- accion de reintento (PAYMENT_FAILED -> AWAITING_PAYMENT) ---------------------------------

    private void failFirstAttempt() {
        service.onIssued(issued(intent1, 1));
        service.onFailed(failed(intent1, 1, "ISSUE_FAILED"));
        w.booking.calls.clear();
        w.requests.writes.clear();
    }

    @Test
    void retryOnlyBornFromPaymentFailedTakesANewHoldAndEmitsTheCommandInOneStep() {
        failFirstAttempt();

        PaymentEventService.RetryResult result = service.retry(w.clinicId, request.id());

        assertEquals(PaymentEventService.RetryResult.REQUESTED, result);
        AppointmentRequest after = now();
        assertEquals(Status.AWAITING_PAYMENT, after.status());
        assertEquals(2, after.activeAttempt());
        assertNotNull(after.activeIntentId());
        assertNotEquals(intent1, after.activeIntentId());
        assertNotEquals(request.holdId(), after.holdId(), "hold nuevo (O-M)");
        assertFalse(after.paymentEventAdopted(), "vuelve a FALSE en el CAS de reintento");
        assertEquals(w.clock.instant().plus(PaymentWorld.WINDOW), after.validUntil());
        assertEquals(PaymentWorld.SLOT_START, after.start());
        assertEquals(java.util.List.of("lock", "hold"), w.booking.calls, "§6.1: bloqueo del medico, hold, solicitud");
        assertEquals(java.util.List.of("casPayment:AWAITING_PAYMENT"), w.requests.writes);

        PaymentRetryRequestedEvent command = (PaymentRetryRequestedEvent) w.events
                .byKey(DomainEventRoutingKeys.PAYMENT_RETRY_REQUESTED).get(0).payload();
        assertEquals(after.activeIntentId(), command.intentId());
        assertEquals(after.holdId(), command.holdId());
        assertEquals(2, command.attemptNumber());
        assertEquals(after.validUntil(), command.validUntil());
        assertEquals(PaymentWorld.DEPOSIT, command.depositCents());
        assertEquals(w.doctorId, command.doctorStaffId());
        assertEquals(request.id(), command.requestId());
        assertFalse(command.toString().contains(w.patientId.toString()), "I9: sin patientId");
        assertFalse(command.toString().contains("5215512345678"));
    }

    @Test
    void theFirstEventOfTheRetryMatchesTheIntentFixedByTheCommand() {
        failFirstAttempt();
        service.retry(w.clinicId, request.id());
        UUID proposed = now().activeIntentId();

        service.onIssued(issued(proposed, 2));

        assertTrue(now().paymentEventAdopted());
        assertEquals(proposed, now().activeIntentId());
    }

    @Test
    void retryIsRefusedFromAnyStatusOtherThanPaymentFailed() {
        assertThrows(IllegalStateException.class, () -> service.retry(w.clinicId, request.id()));

        assertEquals(0, w.booking.callsStartingWith("hold"));
        assertTrue(w.events.byKey(DomainEventRoutingKeys.PAYMENT_RETRY_REQUESTED).isEmpty());
    }

    @Test
    void ifTheSlotIsNoLongerFreeTheRequestStaysPaymentFailedAndThePatientIsTold() {
        failFirstAttempt();
        int before = w.outbound.sent.size();
        w.booking.taken.add(PaymentWorld.SLOT_START);

        PaymentEventService.RetryResult result = service.retry(w.clinicId, request.id());

        assertEquals(PaymentEventService.RetryResult.SLOT_UNAVAILABLE, result);
        assertEquals(Status.PAYMENT_FAILED, now().status());
        assertEquals(1, now().activeAttempt());
        assertTrue(w.events.byKey(DomainEventRoutingKeys.PAYMENT_RETRY_REQUESTED).isEmpty());
        assertEquals(before + 1, w.outbound.sent.size());
    }

    @Test
    void aLostCasOnRetryReleasesTheNewHoldAndFails() {
        failFirstAttempt();
        w.requests.loseNextCas = true;

        assertThrows(IllegalStateException.class, () -> service.retry(w.clinicId, request.id()));

        assertEquals(Status.PAYMENT_FAILED, now().status());
        assertTrue(w.events.byKey(DomainEventRoutingKeys.PAYMENT_RETRY_REQUESTED).isEmpty());
        assertEquals(1, w.booking.callsStartingWith("release"), "el hold nuevo no queda huerfano");
    }

    @Test
    void retryOfAnUnknownRequestFails() {
        assertThrows(IllegalArgumentException.class, () -> service.retry(w.clinicId, UUID.randomUUID()));
    }
}
