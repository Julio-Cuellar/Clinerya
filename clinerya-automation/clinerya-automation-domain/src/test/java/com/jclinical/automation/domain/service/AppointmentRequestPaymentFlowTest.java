package com.jclinical.automation.domain.service;

import com.jclinical.automation.domain.model.AppointmentRequest;
import com.jclinical.automation.domain.model.AppointmentRequest.ProposedOption;
import com.jclinical.automation.domain.model.AppointmentRequest.Status;
import com.jclinical.automation.domain.model.AppointmentRequestResolvedEvent;
import com.jclinical.automation.domain.model.AppointmentRequestResolvedEvent.Outcome;
import com.jclinical.automation.domain.model.AvailableSlot;
import com.jclinical.automation.domain.ports.out.AppointmentRequestPort.ChoiceResult;
import com.jclinical.automation.domain.ports.out.AppointmentRequestPort.NewAppointmentRequest;
import com.jclinical.automation.domain.ports.out.AppointmentRequestPort.SlotNoLongerAvailableException;
import com.jclinical.automation.domain.ports.out.DepositDecisionPort.DepositDecision;
import com.jclinical.automation.domain.service.AppointmentRequestServiceTest.FakeBooking;
import com.jclinical.automation.domain.service.AppointmentRequestServiceTest.FakeSlots;
import com.jclinical.automation.domain.service.AppointmentRequestServiceTest.InMemoryRequests;
import com.jclinical.core.events.DomainEventRoutingKeys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A1 (C-3, C-5, E10, E13, I12): cuando la politica exige anticipo, aceptar o elegir una opcion NO agenda: la
 * solicitud pasa a AWAITING_PAYMENT por compare-and-set, en una sola transaccion, renovando antes el apartado y
 * emitiendo request.resolved(PAYMENT_REQUIRED). Sin anticipo todo sigue como antes.
 */
class AppointmentRequestPaymentFlowTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 28, 8, 0);
    private static final Instant NOW_INSTANT = NOW.toInstant(ZoneOffset.UTC);
    private static final LocalDateTime START = LocalDateTime.of(2026, 9, 29, 10, 0);
    private static final long DEPOSIT = 50_000L;

    private final UUID clinicId = UUID.randomUUID();
    private final UUID conversationId = UUID.randomUUID();
    private final UUID patientId = UUID.randomUUID();
    private final UUID doctorId = UUID.randomUUID();
    private final UUID doctorUserId = UUID.randomUUID();

    private final InMemoryRequests requests = new InMemoryRequests();
    private final FakeBooking booking = new FakeBooking();
    private final FakeSlots slots = new FakeSlots();
    private final List<Object> events = new ArrayList<>();
    private final List<String> routingKeys = new ArrayList<>();
    private final List<DepositDecision> asked = new ArrayList<>();
    private long deposit = DEPOSIT;

    private AppointmentRequestService service;

    @BeforeEach
    void setUp() {
        booking.doctorOfUser.put(doctorUserId, doctorId);
        service = serviceAt(NOW);
    }

    // ---- el medico acepta -------------------------------------------------------------------

    @Test
    void acceptingWithADepositDoesNotBookAndWaitsForPayment() {
        UUID requestId = service.submit(newRequest(START, null));
        UUID holdId = requests.byId.get(requestId).holdId();

        AppointmentRequest awaiting = service.accept(doctorUserId, clinicId, requestId);

        assertEquals(Status.AWAITING_PAYMENT, awaiting.status());
        assertEquals(Status.AWAITING_PAYMENT, requests.byId.get(requestId).status());
        assertTrue(booking.booked.isEmpty(), "no existe cita hasta payment.codi.confirmed");
        assertNull(awaiting.appointmentId());
        assertEquals(DEPOSIT, awaiting.depositCents());
        assertEquals(0, awaiting.activeAttempt());
        assertNull(awaiting.activeIntentId());
        assertFalse(awaiting.paymentEventAdopted());
        assertEquals(holdId, awaiting.holdId());
        assertTrue(booking.active.containsKey(holdId), "el apartado sigue vivo");
    }

    @Test
    void theHoldIsRenewedToTheDefaultPaymentWindowAndValidUntilIsTheResultingExpiry() {
        UUID requestId = service.submit(newRequest(START, null));
        UUID holdId = requests.byId.get(requestId).holdId();

        AppointmentRequest awaiting = service.accept(doctorUserId, clinicId, requestId);

        Instant expected = NOW_INSTANT.plus(Duration.ofMinutes(30));
        assertEquals(expected, booking.renewed.get(holdId));
        assertEquals(expected, awaiting.validUntil());
    }

    @Test
    void theWindowComesFromThePolicy() {
        service.setPaymentPolicy(new PaymentWindowPolicy(Duration.ofMinutes(45), Duration.ofMinutes(3), Duration.ofMinutes(1)));
        UUID requestId = service.submit(newRequest(START, null));

        AppointmentRequest awaiting = service.accept(doctorUserId, clinicId, requestId);

        assertEquals(NOW_INSTANT.plus(Duration.ofMinutes(45)), awaiting.validUntil());
    }

    @Test
    void theDoctorLockIsTakenBeforeTheHoldIsRenewedAndTheRequestIsWrittenLast() {
        UUID requestId = service.submit(newRequest(START, null));
        UUID holdId = requests.byId.get(requestId).holdId();
        booking.calls.clear();
        requests.writes.clear();

        service.accept(doctorUserId, clinicId, requestId);

        assertEquals(List.of("lock", "renew:" + holdId), booking.calls, "orden global de §6.1: medico, apartado, solicitud");
        assertEquals(List.of("cas:AWAITING_PAYMENT"), requests.writes);
    }

    @Test
    void acceptingWithADepositPublishesPaymentRequiredWithTheNewContractFields() {
        UUID requestId = service.submit(newRequest(START, null));
        UUID holdId = requests.byId.get(requestId).holdId();

        service.accept(doctorUserId, clinicId, requestId);

        AppointmentRequestResolvedEvent event = singleEvent();
        assertEquals(Outcome.PAYMENT_REQUIRED, event.outcome());
        assertEquals(requestId, event.requestId());
        assertEquals(clinicId, event.clinicId());
        assertEquals(conversationId, event.conversationId());
        assertEquals(holdId, event.holdId());
        assertEquals(doctorId, event.doctorStaffId());
        assertEquals(DEPOSIT, event.depositCents());
        assertEquals(NOW_INSTANT.plus(Duration.ofMinutes(30)), event.validUntil());
        assertEquals(START, event.start());
        assertEquals(START.plusMinutes(30), event.end());
        assertEquals(DomainEventRoutingKeys.APPOINTMENT_REQUEST_RESOLVED, routingKeys.get(0));
    }

    @Test
    void theEventCarriesNoPatientIdentifier() {
        UUID requestId = service.submit(newRequest(START, null));
        service.accept(doctorUserId, clinicId, requestId);

        String rendered = singleEvent().toString();

        assertFalse(rendered.contains(patientId.toString()), "I9: el evento no lleva patientId");
        assertFalse(rendered.contains("5215512345678"), "ni el telefono");
        assertFalse(rendered.contains("Ana López"), "ni el nombre del paciente");
    }

    @Test
    void withoutADepositTheAcceptanceBooksExactlyAsBefore() {
        deposit = 0;
        UUID requestId = service.submit(newRequest(START, null));

        AppointmentRequest booked = service.accept(doctorUserId, clinicId, requestId);

        assertEquals(Status.BOOKED, booked.status());
        assertEquals(booking.appointmentId, booked.appointmentId());
        assertEquals(Outcome.BOOKED, singleEvent().outcome());
        assertTrue(booking.renewed.isEmpty(), "sin anticipo no se renueva nada");
    }

    @Test
    void theDefaultPolicyNeverRequiresADeposit() {
        AppointmentRequestService plain = new AppointmentRequestService(requests, booking, slots,
                (key, payload) -> events.add(payload), request -> { }, Clock.fixed(NOW_INSTANT, ZoneOffset.UTC));
        UUID requestId = plain.submit(newRequest(START, null));

        assertEquals(Status.BOOKED, plain.accept(doctorUserId, clinicId, requestId).status());
    }

    @Test
    void aRescheduleNeverAsksForADepositAndTheDecisionIsNotEvenConsulted() {
        UUID replaced = UUID.randomUUID();
        UUID requestId = service.submit(newRequest(START, replaced));

        AppointmentRequest booked = service.accept(doctorUserId, clinicId, requestId);

        assertEquals(Status.BOOKED, booked.status());
        assertTrue(asked.isEmpty(), "O-M: «sin anticipo» con replacesAppointmentId lo decide el dominio");
    }

    @Test
    void aRejectedRenewalMeansTheRequestExpiredAndNothingChanges() {
        UUID requestId = service.submit(newRequest(START, null));
        booking.rejectRenewWith = "El cupo apartado ya venció o fue liberado.";

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> service.accept(doctorUserId, clinicId, requestId));

        assertTrue(error.getMessage().contains("venció"), error.getMessage());
        assertEquals(Status.PENDING, requests.byId.get(requestId).status());
        assertTrue(events.isEmpty());
        assertTrue(booking.booked.isEmpty());
    }

    @Test
    void losingTheCompareAndSetRaceProducesNoEvent() {
        UUID requestId = service.submit(newRequest(START, null));
        requests.loseNextCas = true;

        assertThrows(IllegalStateException.class, () -> service.accept(doctorUserId, clinicId, requestId));

        assertEquals(Status.PENDING, requests.byId.get(requestId).status());
        assertTrue(events.isEmpty());
    }

    // ---- el paciente elige una opcion propuesta ---------------------------------------------

    @Test
    void choosingAnOptionWithADepositWaitsForPaymentAndKeepsTheChosenHoldAndSlot() {
        UUID requestId = service.submit(newRequest(START, null));
        AppointmentRequest proposed = service.proposeOptions(doctorUserId, clinicId, requestId,
                List.of(slot(START.plusDays(1)), slot(START.plusDays(2))));
        events.clear();
        ProposedOption first = proposed.proposedOptions().get(0);
        ProposedOption second = proposed.proposedOptions().get(1);
        booking.calls.clear();

        ChoiceResult result = service.choose(clinicId, requestId, second.start(), second.end());

        assertTrue(result.paymentRequired());
        assertNull(result.appointmentId());
        AppointmentRequest awaiting = requests.byId.get(requestId);
        assertEquals(Status.AWAITING_PAYMENT, awaiting.status());
        assertEquals(second.holdId(), awaiting.holdId(), "C-5: hold_id de la opcion elegida");
        assertEquals(second.start(), awaiting.start());
        assertEquals(second.end(), awaiting.end());
        assertEquals(List.of(), awaiting.proposedOptions());
        assertTrue(booking.booked.isEmpty(), "no existe cita hasta payment.codi.confirmed");
        assertEquals(List.of("lock", "renew:" + second.holdId(), "release:" + first.holdId()), booking.calls,
                "se renueva primero la elegida y solo despues se liberan las demas");
        AppointmentRequestResolvedEvent event = singleEvent();
        assertEquals(Outcome.PAYMENT_REQUIRED, event.outcome());
        assertEquals(second.holdId(), event.holdId());
        assertEquals(second.start(), event.start());
        assertEquals(second.end(), event.end());
        assertEquals(NOW_INSTANT.plus(Duration.ofMinutes(30)), event.validUntil());
        assertEquals(DEPOSIT, event.depositCents());
    }

    @Test
    void theOtherOptionsAreReleasedInHoldIdOrder() {
        UUID requestId = service.submit(newRequest(START, null));
        AppointmentRequest proposed = service.proposeOptions(doctorUserId, clinicId, requestId,
                List.of(slot(START.plusDays(1)), slot(START.plusDays(2)), slot(START.plusDays(3))));
        ProposedOption chosen = proposed.proposedOptions().get(1);
        booking.calls.clear();

        service.choose(clinicId, requestId, chosen.start(), chosen.end());

        List<UUID> releases = booking.calls.stream().filter(call -> call.startsWith("release:"))
                .map(call -> UUID.fromString(call.substring("release:".length()))).toList();
        assertEquals(releases.stream().sorted().toList(), releases, "O-L: dentro del bloqueo, orden por id del hold");
        assertEquals(2, releases.size());
    }

    @Test
    void anExpiredChosenHoldIsTreatedAsTakenAndNothingIsReleasedOrChanged() {
        UUID requestId = service.submit(newRequest(START, null));
        AppointmentRequest proposed = service.proposeOptions(doctorUserId, clinicId, requestId,
                List.of(slot(START.plusDays(1)), slot(START.plusDays(2))));
        events.clear();
        booking.rejectRenewWith = "El cupo apartado ya venció o fue liberado.";
        booking.calls.clear();
        ProposedOption option = proposed.proposedOptions().get(1);

        assertThrows(SlotNoLongerAvailableException.class,
                () -> service.choose(clinicId, requestId, option.start(), option.end()));

        assertEquals(Status.OPTIONS_PROPOSED, requests.byId.get(requestId).status(), "O-O: sigue hasta declineOptions");
        assertEquals(2, requests.byId.get(requestId).proposedOptions().size());
        assertTrue(booking.calls.stream().noneMatch(call -> call.startsWith("release:")));
        assertTrue(events.isEmpty());
    }

    @Test
    void choosingWithoutADepositBooksDirectlyAsBefore() {
        deposit = 0;
        UUID requestId = service.submit(newRequest(START, null));
        AppointmentRequest proposed = service.proposeOptions(doctorUserId, clinicId, requestId,
                List.of(slot(START.plusDays(1))));
        ProposedOption option = proposed.proposedOptions().get(0);

        ChoiceResult result = service.choose(clinicId, requestId, option.start(), option.end());

        assertFalse(result.paymentRequired());
        assertEquals(booking.appointmentId, result.appointmentId());
        assertEquals(Status.BOOKED, requests.byId.get(requestId).status());
    }

    @Test
    void choosingAnOptionOfARescheduleNeverAsksForADeposit() {
        UUID requestId = service.submit(newRequest(START, UUID.randomUUID()));
        AppointmentRequest proposed = service.proposeOptions(doctorUserId, clinicId, requestId,
                List.of(slot(START.plusDays(1))));
        ProposedOption option = proposed.proposedOptions().get(0);

        assertFalse(service.choose(clinicId, requestId, option.start(), option.end()).paymentRequired());
        assertEquals(Status.BOOKED, requests.byId.get(requestId).status());
    }

    @Test
    void theLegacyChooseOptionStillReturnsTheAppointmentWhenThereIsNoDeposit() {
        deposit = 0;
        UUID requestId = service.submit(newRequest(START, null));
        ProposedOption option = service.proposeOptions(doctorUserId, clinicId, requestId, List.of(slot(START.plusDays(1))))
                .proposedOptions().get(0);

        assertEquals(booking.appointmentId, service.chooseOption(clinicId, requestId, option.start(), option.end()));
    }

    // ---- barrido (E10) ----------------------------------------------------------------------

    @Test
    void theSweepExpiresAnUnadoptedAwaitingPaymentRequestAfterTheMarginAndReleasesItsHold() {
        UUID requestId = awaitingRequest();
        AppointmentRequest awaiting = requests.byId.get(requestId);
        events.clear();
        booking.calls.clear();

        int expired = serviceAt(NOW.plusMinutes(34)).expireOverdue();

        assertEquals(1, expired);
        assertEquals(Status.EXPIRED, requests.byId.get(requestId).status());
        assertTrue(booking.calls.contains("release:" + awaiting.holdId()), "E10: libera el hold en AWAITING_PAYMENT");
        assertEquals("lock", booking.calls.get(0), "bloqueo del medico antes de tocar la solicitud");
        AppointmentRequestResolvedEvent event = singleEvent();
        assertEquals(Outcome.EXPIRED, event.outcome());
        assertEquals(DEPOSIT, event.depositCents(), "permite avisar al paciente que el anticipo no llego");
    }

    @Test
    void theSweepDoesNotExpireBeforeValidUntilPlusTheMargin() {
        UUID requestId = awaitingRequest();
        events.clear();

        assertEquals(0, serviceAt(NOW.plusMinutes(32)).expireOverdue(), "valid_until + M_barrido = 33 min");
        assertEquals(Status.AWAITING_PAYMENT, requests.byId.get(requestId).status());
        assertTrue(events.isEmpty());
    }

    @Test
    void aRequestWithAnAppliedPaymentEventIsNeverSwept() {
        UUID requestId = awaitingRequest();
        AppointmentRequest awaiting = requests.byId.get(requestId);
        requests.byId.put(requestId, new AppointmentRequest(awaiting.id(), awaiting.clinicId(), awaiting.conversationId(),
                awaiting.patientId(), awaiting.patientName(), awaiting.patientPhone(), awaiting.doctorStaffId(),
                awaiting.doctorName(), awaiting.start(), awaiting.end(), awaiting.holdId(), awaiting.status(),
                awaiting.proposedOptions(), null, null, awaiting.createdAt(), awaiting.respondedAt(), null, null,
                awaiting.validUntil(), true, UUID.randomUUID(), 1, awaiting.depositCents()));
        events.clear();

        assertEquals(0, serviceAt(NOW.plusHours(5)).expireOverdue());
        assertEquals(Status.AWAITING_PAYMENT, requests.byId.get(requestId).status());
    }

    @Test
    void ifTheAdoptionWinsTheRaceTheSweepHasNoEffects() {
        UUID requestId = awaitingRequest();
        events.clear();
        booking.calls.clear();
        requests.loseNextCas = true;

        assertEquals(0, serviceAt(NOW.plusMinutes(34)).expireOverdue());

        assertEquals(Status.AWAITING_PAYMENT, requests.byId.get(requestId).status());
        assertTrue(events.isEmpty());
        assertTrue(booking.calls.stream().noneMatch(call -> call.startsWith("release:")), "el hold no se libera si perdio el CAS");
    }

    @Test
    void theSweepStillReleasesThePendingHoldAndUsesCompareAndSet() {
        UUID requestId = service.submit(newRequest(START, null));
        UUID holdId = requests.byId.get(requestId).holdId();
        events.clear();
        requests.writes.clear();

        assertEquals(1, serviceAt(NOW.plusHours(25)).expireOverdue());

        assertEquals(Status.EXPIRED, requests.byId.get(requestId).status());
        assertTrue(booking.released.contains(holdId));
        assertEquals(List.of("cas:EXPIRED"), requests.writes);
        assertEquals(Outcome.EXPIRED, singleEvent().outcome());
    }

    @Test
    void eachRequestIsSweptInItsOwnTransactionAndOneFailureDoesNotStopTheRest() {
        UUID first = service.submit(newRequest(START, null));
        UUID second = service.submit(newRequest(START.plusDays(1), null));
        events.clear();
        AtomicInteger transactions = new AtomicInteger();
        AppointmentRequestService sweeper = serviceAt(NOW.plusHours(25));
        sweeper.setTransactionBoundary(new AppointmentRequestService.TransactionBoundary() {
            @Override
            public <T> T execute(java.util.function.Supplier<T> action) {
                if (transactions.incrementAndGet() == 1) {
                    throw new IllegalStateException("fallo tecnico en la primera solicitud");
                }
                return action.get();
            }
        });

        int expired = sweeper.expireOverdue();

        assertEquals(2, transactions.get(), "una transaccion por solicitud");
        assertEquals(1, expired);
        assertEquals(Status.PENDING, requests.byId.get(first).status());
        assertEquals(Status.EXPIRED, requests.byId.get(second).status());
    }

    // ---- utilidades -------------------------------------------------------------------------

    private UUID awaitingRequest() {
        UUID requestId = service.submit(newRequest(START, null));
        service.accept(doctorUserId, clinicId, requestId);
        return requestId;
    }

    private AppointmentRequestService serviceAt(LocalDateTime now) {
        AppointmentRequestService created = new AppointmentRequestService(requests, booking, slots,
                (routingKey, payload) -> {
                    routingKeys.add(routingKey);
                    events.add(payload);
                }, request -> { }, Clock.fixed(now.toInstant(ZoneOffset.UTC), ZoneOffset.UTC));
        created.setDepositDecision(request -> {
            DepositDecision decision = new DepositDecision(deposit);
            asked.add(decision);
            return decision;
        });
        return created;
    }

    private NewAppointmentRequest newRequest(LocalDateTime start, UUID replaces) {
        return new NewAppointmentRequest(clinicId, conversationId, patientId, doctorId, start, start.plusMinutes(30),
                "5215512345678", "Ana López", "Dra. B", replaces);
    }

    private static AvailableSlot slot(LocalDateTime start) {
        return new AvailableSlot(start, start.plusMinutes(30));
    }

    private AppointmentRequestResolvedEvent singleEvent() {
        assertEquals(1, events.size(), events.toString());
        return (AppointmentRequestResolvedEvent) events.get(0);
    }
}
