package com.jclinical.automation.domain.payment;

import com.jclinical.automation.domain.model.AppointmentRequest;
import com.jclinical.automation.domain.model.AppointmentRequest.Status;
import com.jclinical.automation.domain.model.AppointmentRequestResolvedEvent;
import com.jclinical.automation.domain.model.AppointmentRequestResolvedEvent.Outcome;
import com.jclinical.automation.domain.payment.PaymentWorld.HoldState;
import com.jclinical.automation.domain.ports.out.SlotBookingPort.PaidBookingRejection;
import com.jclinical.automation.domain.service.PaymentEventService;
import com.jclinical.core.events.AppointmentBookingFailedEvent;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.core.events.PaymentCodiConfirmedEvent;
import com.jclinical.core.events.PaymentCodiFailedEvent;
import com.jclinical.core.events.PaymentCodiIssuedEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A5 (CLINYA-80): {@code payment.codi.confirmed(n)} -> TX unica (bloqueo del medico -> hold -> solicitud): reserva +
 * CAS a BOOKED + outbox; acepta desde AWAITING_PAYMENT o PAYMENT_FAILED solo si {@code n == activeAttempt}. F-01: todo
 * confirmed que no pueda convertirse en BOOKED publica {@code appointment.booking.failed}; nunca se descarta en silencio.
 */
class PaymentConfirmedConsumerTest {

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

    private PaymentCodiConfirmedEvent confirmed(UUID intentId, int attempt) {
        return new PaymentCodiConfirmedEvent(UUID.randomUUID(), w.clinicId, request.id(), intentId, attempt,
                PaymentWorld.DEPOSIT, w.clock.instant(), w.clock.instant());
    }

    private AppointmentRequest now() {
        return w.current(request.id());
    }

    private List<AppointmentBookingFailedEvent> bookingFailures() {
        return w.events.byKey(DomainEventRoutingKeys.APPOINTMENT_BOOKING_FAILED).stream()
                .map(published -> (AppointmentBookingFailedEvent) published.payload()).toList();
    }

    private void failFirstAttempt() {
        service.onIssued(new PaymentCodiIssuedEvent(UUID.randomUUID(), w.clinicId, request.id(), intent1, 1, null,
                w.clock.instant()));
        service.onFailed(new PaymentCodiFailedEvent(UUID.randomUUID(), w.clinicId, request.id(), intent1, 1, "CLOSED",
                w.clock.instant()));
        w.booking.calls.clear();
        w.requests.writes.clear();
        w.events.published.clear();
        w.outbound.sent.clear();
    }

    // ---- camino feliz ---------------------------------------------------------------------------

    @Test
    void aConfirmedPaymentBooksTheHeldSlotAndMovesTheRequestToBookedInOneStep() {
        service.onConfirmed(confirmed(intent1, 1));

        AppointmentRequest after = now();
        assertEquals(Status.BOOKED, after.status());
        assertEquals(PaymentWorld.DEPOSIT, after.depositCents());
        assertEquals(w.booking.appointmentId, after.appointmentId());
        assertEquals(intent1, after.activeIntentId(), "se conserva el intent pagado: un confirmed repetido es idempotente");
        assertEquals(1, after.activeAttempt());
        assertTrue(after.paymentEventAdopted());
        assertEquals(HoldState.CONSUMED, w.booking.stateOf(request.holdId()));
        assertTrue(bookingFailures().isEmpty());
        assertEquals(List.of("lock", "bookPaid:" + request.holdId()), w.booking.calls, "§6.1: medico, hold, solicitud");
        assertEquals(List.of("casPayment:BOOKED"), w.requests.writes);
    }

    @Test
    void thePatientGetsTheConfirmationOnlyAfterBookedThroughRequestResolved() {
        assertTrue(w.events.published.isEmpty(), "antes del pago no hay confirmacion");

        service.onConfirmed(confirmed(intent1, 1));

        assertEquals(1, w.events.published.size());
        AppointmentRequestResolvedEvent resolved = (AppointmentRequestResolvedEvent) w.events
                .byKey(DomainEventRoutingKeys.APPOINTMENT_REQUEST_RESOLVED).get(0).payload();
        assertEquals(Outcome.BOOKED, resolved.outcome());
        assertEquals(request.id(), resolved.requestId());
        assertEquals(request.conversationId(), resolved.conversationId());
        assertEquals(request.start(), resolved.start());
        assertFalse(resolved.toString().contains(w.patientId.toString()), "I9: sin patientId");
        assertFalse(resolved.requiresPayment(), "Payments no crea un intent con un BOOKED");
    }

    @Test
    void confirmedAfterIssuedOfTheSameIntentBooks() {
        service.onIssued(new PaymentCodiIssuedEvent(UUID.randomUUID(), w.clinicId, request.id(), intent1, 1, null,
                w.clock.instant()));

        service.onConfirmed(confirmed(intent1, 1));

        assertEquals(Status.BOOKED, now().status());
    }

    @Test
    void aReplayOfTheSameConfirmedEventAfterTheCommitIsANoOp() {
        PaymentCodiConfirmedEvent event = confirmed(intent1, 1);
        w.tx(() -> service.onConfirmed(event));
        int writes = w.requests.writes.size();

        w.tx(() -> service.onConfirmed(event));

        assertEquals(writes, w.requests.writes.size());
        assertEquals(1, w.booking.bookedHolds.size(), "una sola cita");
        assertEquals(1, w.events.published.size(), "un solo evento de cita");
        assertTrue(bookingFailures().isEmpty());
    }

    @Test
    void aSecondConfirmedWithANewIdForTheAlreadyBookedIntentIsANoOpWithoutAFalseAlarm() {
        service.onConfirmed(confirmed(intent1, 1));

        service.onConfirmed(confirmed(intent1, 1));

        assertEquals(1, w.booking.bookedHolds.size());
        assertTrue(bookingFailures().isEmpty(), "D5/override de un pago ya agendado no abre un caso falso");
    }

    // ---- desde PAYMENT_FAILED (pago legitimo tardio del mismo intento) ---------------------------

    @Test
    void aLateConfirmedOfTheSameAttemptFromPaymentFailedTakesAFreshHoldAndBooks() {
        failFirstAttempt();
        assertEquals(Status.PAYMENT_FAILED, now().status());

        service.onConfirmed(confirmed(intent1, 1));

        assertEquals(Status.BOOKED, now().status());
        assertEquals(List.of("lock", "hold"), w.booking.calls.subList(0, 2));
        assertEquals(1, w.booking.bookedHolds.size());
        assertEquals(w.booking.bookedHolds.get(0), now().holdId(), "la solicitud apunta al hold realmente reservado");
        assertTrue(bookingFailures().isEmpty());
    }

    @Test
    void aLateConfirmedFromPaymentFailedWhoseSlotIsTakenPublishesBookingFailedAndClosesTheRequest() {
        failFirstAttempt();
        w.booking.taken.add(PaymentWorld.SLOT_START);

        service.onConfirmed(confirmed(intent1, 1));

        assertEquals(Status.PAYMENT_BOOKING_FAILED, now().status());
        assertEquals(1, bookingFailures().size());
        assertEquals("SLOT_TAKEN", bookingFailures().get(0).reason());
        assertTrue(w.booking.bookedHolds.isEmpty());
        assertEquals(intent1, w.outbound.sent.getLast().paymentIntentId());
        assertEquals(1, w.outbound.sent.getLast().paymentAttempt());
        assertEquals("NOTICE", w.outbound.sent.getLast().paymentMessageKind());
    }

    @Test
    void aConfirmedFromPaymentFailedOfAnotherAttemptIsNotBookable() {
        failFirstAttempt();

        service.onConfirmed(confirmed(intent2, 2));

        assertEquals(Status.PAYMENT_FAILED, now().status());
        assertEquals(1, bookingFailures().size());
        assertEquals(AppointmentBookingFailedEvent.REQUEST_NOT_BOOKABLE, bookingFailures().get(0).reason());
    }

    // ---- F-01: nunca se descarta en silencio -----------------------------------------------------

    @Test
    void aPaymentOfAPreviousAttemptIsLateAndPublishesBookingFailedWithoutBooking() {
        service.onIssued(new PaymentCodiIssuedEvent(UUID.randomUUID(), w.clinicId, request.id(), intent2, 2, null,
                w.clock.instant()));

        service.onConfirmed(confirmed(intent1, 1));

        assertEquals(Status.AWAITING_PAYMENT, now().status());
        assertEquals(intent2, now().activeIntentId());
        assertTrue(w.booking.bookedHolds.isEmpty());
        assertEquals(1, bookingFailures().size());
        AppointmentBookingFailedEvent failure = bookingFailures().get(0);
        assertEquals(AppointmentBookingFailedEvent.REQUEST_NOT_BOOKABLE, failure.reason());
        assertEquals(intent1, failure.intentId());
        assertEquals(1, failure.attemptNumber());
    }

    @Test
    void theSameAttemptWithAnotherIntentIsNotBookable() {
        service.onIssued(new PaymentCodiIssuedEvent(UUID.randomUUID(), w.clinicId, request.id(), intent1, 1, null,
                w.clock.instant()));

        service.onConfirmed(confirmed(intent2, 1));

        assertEquals(1, bookingFailures().size());
        assertTrue(w.booking.bookedHolds.isEmpty());
    }

    @Test
    void aConfirmedAfterTheSweepPublishesBookingFailedRequestNotBookable() {
        w.clock.advance(Duration.ofMinutes(40));
        w.sweeper.expireOverdue();
        assertEquals(Status.EXPIRED, now().status());

        service.onConfirmed(confirmed(intent1, 1));

        assertEquals(Status.EXPIRED, now().status());
        assertEquals(1, bookingFailures().size());
        assertEquals(AppointmentBookingFailedEvent.REQUEST_NOT_BOOKABLE, bookingFailures().get(0).reason());
        assertEquals(request.holdId(), bookingFailures().get(0).holdId());
        assertTrue(w.booking.bookedHolds.isEmpty());
    }

    @Test
    void aConfirmedForAnUnknownRequestStillPublishesBookingFailed() {
        PaymentCodiConfirmedEvent stranger = new PaymentCodiConfirmedEvent(UUID.randomUUID(), w.clinicId, UUID.randomUUID(),
                intent1, 1, 1L, w.clock.instant(), w.clock.instant());

        service.onConfirmed(stranger);

        assertEquals(1, bookingFailures().size());
        assertNull(bookingFailures().get(0).holdId());
        assertEquals(AppointmentBookingFailedEvent.REQUEST_NOT_BOOKABLE, bookingFailures().get(0).reason());
    }

    @Test
    void theBookingFailedEventIdIsDeterministicPerIntentSoDuplicatesAreDeduplicatedDownstream() {
        w.clock.advance(Duration.ofMinutes(40));
        w.sweeper.expireOverdue();

        service.onConfirmed(confirmed(intent1, 1));
        service.onConfirmed(confirmed(intent1, 1));

        assertEquals(2, bookingFailures().size());
        assertEquals(bookingFailures().get(0).eventId(), bookingFailures().get(1).eventId());
    }

    // ---- rechazos de negocio: la TX hace commit con booking.failed ----------------------------------

    @Test
    void aBusinessRejectionCommitsTheInboxTheCasAndTheBookingFailedOutbox() {
        for (PaidBookingRejection rejection : PaidBookingRejection.values()) {
            PaymentWorld world = new PaymentWorld();
            AppointmentRequest awaiting = world.awaitingPayment();
            world.booking.rejectPaidBookingWith = rejection;
            PaymentCodiConfirmedEvent event = new PaymentCodiConfirmedEvent(UUID.randomUUID(), world.clinicId, awaiting.id(),
                    intent1, 1, 1L, world.clock.instant(), world.clock.instant());

            world.tx(() -> world.service.onConfirmed(event));

            AppointmentRequest after = world.current(awaiting.id());
            assertEquals(Status.PAYMENT_BOOKING_FAILED, after.status(), rejection.name());
            assertTrue(world.inbox.consumed.contains(event.eventId()), "el inbox se confirma con el commit");
            AppointmentBookingFailedEvent failure = (AppointmentBookingFailedEvent) world.events
                    .byKey(DomainEventRoutingKeys.APPOINTMENT_BOOKING_FAILED).get(0).payload();
            assertEquals(rejection.name(), failure.reason());
            assertEquals(awaiting.holdId(), failure.holdId());
            assertEquals(intent1, failure.intentId());
            assertEquals(world.clinicId, failure.clinicId());
            assertEquals(HoldState.RELEASED, world.booking.stateOf(awaiting.holdId()), "el apartado no queda huerfano");
            assertEquals(1, world.outbound.sent.size(), "el paciente sabe que se recibio el pago");
        }
    }

    @Test
    void aRejectedBookingIsNeverRetriedByAReplay() {
        w.booking.rejectPaidBookingWith = PaidBookingRejection.START_IN_PAST;
        PaymentCodiConfirmedEvent event = confirmed(intent1, 1);
        w.tx(() -> service.onConfirmed(event));

        w.tx(() -> service.onConfirmed(event));

        assertEquals(1, bookingFailures().size());
        assertEquals(1, w.booking.callsStartingWith("bookPaid"));
    }

    // ---- errores tecnicos: todo revierte y el redelivery funciona ------------------------------------

    @Test
    void aFailureBetweenBookAndBookedRollsBackEverythingAndTheRedeliveryBooks() {
        PaymentCodiConfirmedEvent event = confirmed(intent1, 1);
        w.requests.loseNextCas = true;

        assertThrows(IllegalStateException.class, () -> w.tx(() -> service.onConfirmed(event)));

        assertEquals(Status.AWAITING_PAYMENT, now().status());
        assertEquals(HoldState.ACTIVE, w.booking.stateOf(request.holdId()), "el hold sigue ACTIVE (E8)");
        assertTrue(w.booking.bookedHolds.isEmpty(), "no queda cita");
        assertFalse(w.inbox.consumed.contains(event.eventId()));
        assertTrue(w.events.published.isEmpty());

        w.tx(() -> service.onConfirmed(event));

        assertEquals(Status.BOOKED, now().status());
        assertEquals(1, w.booking.bookedHolds.size());
    }

    @Test
    void aTechnicalAgendaErrorRollsBackAndNothingIsPublished() {
        w.booking.technicalFailureOnBook = new IllegalStateException("conexion perdida");
        PaymentCodiConfirmedEvent event = confirmed(intent1, 1);

        assertThrows(IllegalStateException.class, () -> w.tx(() -> service.onConfirmed(event)));

        assertEquals(Status.AWAITING_PAYMENT, now().status());
        assertFalse(w.inbox.consumed.contains(event.eventId()));
        assertTrue(bookingFailures().isEmpty(), "un error tecnico no es un rechazo de negocio");

        w.booking.technicalFailureOnBook = null;
        w.tx(() -> service.onConfirmed(event));
        assertEquals(Status.BOOKED, now().status());
    }

    @Test
    void theCommitFollowedByAFailureBeforeTheAckIsANoOpOnRedelivery() {
        PaymentCodiConfirmedEvent event = confirmed(intent1, 1);
        w.tx(() -> service.onConfirmed(event));
        // el ACK se perdio: el broker reentrega el mismo mensaje

        w.tx(() -> service.onConfirmed(event));

        assertEquals(1, w.booking.bookedHolds.size());
        assertEquals(Status.BOOKED, now().status());
    }

    @Test
    void aMalformedConfirmedEventIsRejectedWithoutTouchingAnything() {
        PaymentCodiConfirmedEvent bad = new PaymentCodiConfirmedEvent(UUID.randomUUID(), w.clinicId, request.id(), intent1, 0, 1L,
                w.clock.instant(), w.clock.instant());

        assertThrows(IllegalArgumentException.class, () -> service.onConfirmed(bad));

        assertEquals(Status.AWAITING_PAYMENT, now().status());
        assertTrue(w.inbox.consumed.isEmpty());
    }
}
