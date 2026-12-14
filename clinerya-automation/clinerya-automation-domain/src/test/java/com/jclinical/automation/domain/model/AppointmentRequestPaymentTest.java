package com.jclinical.automation.domain.model;

import com.jclinical.automation.domain.model.AppointmentRequest.ProposedOption;
import com.jclinical.automation.domain.model.AppointmentRequest.Status;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * M5 / I12: una solicitud puede esperar el anticipo. Al entrar a AWAITING_PAYMENT se fijan la cota de pago
 * (validUntil), el anticipo en centavos y el hold vigente; el intento activo arranca en 0 sin intent y sin
 * evento de pago adoptado (C-4).
 */
class AppointmentRequestPaymentTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 12, 9, 0);
    private static final Instant VALID_UNTIL = Instant.parse("2026-12-12T15:30:00Z");

    @Test
    void aLegacyRequestHasNoPaymentData() {
        AppointmentRequest request = pending();

        assertNull(request.validUntil());
        assertFalse(request.paymentEventAdopted());
        assertNull(request.activeIntentId());
        assertEquals(0, request.activeAttempt());
        assertNull(request.depositCents());
    }

    @Test
    void enteringAwaitingPaymentFixesTheDepositTheBoundAndTheChosenHold() {
        AppointmentRequest request = pending();
        UUID chosenHold = UUID.randomUUID();
        LocalDateTime newStart = NOW.plusDays(2);

        AppointmentRequest awaiting = request.awaitingPayment(chosenHold, newStart, newStart.plusMinutes(30), 50_000L,
                VALID_UNTIL, NOW);

        assertEquals(Status.AWAITING_PAYMENT, awaiting.status());
        assertEquals(chosenHold, awaiting.holdId());
        assertEquals(newStart, awaiting.start());
        assertEquals(newStart.plusMinutes(30), awaiting.end());
        assertEquals(50_000L, awaiting.depositCents());
        assertEquals(VALID_UNTIL, awaiting.validUntil());
        assertEquals(0, awaiting.activeAttempt());
        assertNull(awaiting.activeIntentId());
        assertFalse(awaiting.paymentEventAdopted());
        assertEquals(NOW, awaiting.respondedAt());
        assertEquals(request.id(), awaiting.id());
        assertEquals(request.serviceId(), awaiting.serviceId());
    }

    @Test
    void choosingAnOptionClearsTheProposedOptions() {
        AppointmentRequest proposed = pending().optionsProposed(
                List.of(new ProposedOption(UUID.randomUUID(), NOW.plusDays(1), NOW.plusDays(1).plusMinutes(30))), NOW);

        AppointmentRequest awaiting = proposed.awaitingPayment(UUID.randomUUID(), NOW.plusDays(1),
                NOW.plusDays(1).plusMinutes(30), 10_000L, VALID_UNTIL, NOW.plusHours(1));

        assertEquals(List.of(), awaiting.proposedOptions());
        assertEquals(NOW, awaiting.respondedAt(), "conserva el instante en que el medico respondio");
    }

    @Test
    void theDepositMustBePositive() {
        AppointmentRequest request = pending();
        UUID hold = UUID.randomUUID();

        assertThrows(IllegalArgumentException.class,
                () -> request.awaitingPayment(hold, NOW, NOW.plusMinutes(30), 0L, VALID_UNTIL, NOW));
        assertThrows(IllegalArgumentException.class,
                () -> request.awaitingPayment(hold, NOW, NOW.plusMinutes(30), -1L, VALID_UNTIL, NOW));
        assertThrows(NullPointerException.class,
                () -> request.awaitingPayment(hold, NOW, NOW.plusMinutes(30), 100L, null, NOW));
    }

    @Test
    void anAwaitingPaymentRequestDoesNotFollowTheDoctorResponseWindow() {
        AppointmentRequest awaiting = pending().awaitingPayment(UUID.randomUUID(), NOW, NOW.plusMinutes(30), 100L,
                VALID_UNTIL, NOW);

        assertFalse(awaiting.isOverdueAt(NOW.plusDays(30)), "su vencimiento lo decide el predicado de pago (I12)");
    }

    @Test
    void expiringKeepsThePaymentDataForAudit() {
        AppointmentRequest expired = pending().awaitingPayment(UUID.randomUUID(), NOW, NOW.plusMinutes(30), 100L,
                VALID_UNTIL, NOW).expired();

        assertEquals(Status.EXPIRED, expired.status());
        assertEquals(100L, expired.depositCents());
        assertEquals(VALID_UNTIL, expired.validUntil());
    }

    @Test
    void theNewStatusesExist() {
        assertEquals(Status.PAYMENT_FAILED, Status.valueOf("PAYMENT_FAILED"));
        assertEquals(Status.PAYMENT_BOOKING_FAILED, Status.valueOf("PAYMENT_BOOKING_FAILED"));
    }

    @Test
    void paymentTransitionsRejectInvalidSourceStates() {
        AppointmentRequest request = pending();

        assertThrows(IllegalStateException.class, () -> request.paymentFailed(1));
        assertThrows(IllegalStateException.class,
                () -> request.paymentRetry(UUID.randomUUID(), VALID_UNTIL, UUID.randomUUID(), 2));
        assertThrows(IllegalStateException.class,
                () -> request.bookedByPayment(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1, NOW));
        assertThrows(IllegalStateException.class,
                () -> request.paymentBookingFailed(UUID.randomUUID(), 1));
        assertThrows(IllegalStateException.class,
                () -> request.booked(UUID.randomUUID(), NOW).awaitingPayment(
                        UUID.randomUUID(), NOW, NOW.plusMinutes(30), 100, VALID_UNTIL, NOW));
    }

    @Test
    void safeBookingIsAllowedOnlyFromDoctorAcceptOrPatientChoice() {
        AppointmentRequest request = pending();
        assertEquals(Status.BOOKED, request.booked(UUID.randomUUID(), NOW).status());

        AppointmentRequest proposed = request.optionsProposed(List.of(), NOW);
        assertEquals(Status.BOOKED, proposed.booked(UUID.randomUUID(), NOW).status());
        assertThrows(IllegalStateException.class, () -> request.paymentFailed(1));
    }

    private static AppointmentRequest pending() {
        return new AppointmentRequest(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "Ana",
                "5215512345678", UUID.randomUUID(), "Dra. B", NOW.plusDays(1), NOW.plusDays(1).plusMinutes(30),
                UUID.randomUUID(), Status.PENDING, List.of(), null, null, NOW.minusHours(1), null, null, UUID.randomUUID());
    }
}
