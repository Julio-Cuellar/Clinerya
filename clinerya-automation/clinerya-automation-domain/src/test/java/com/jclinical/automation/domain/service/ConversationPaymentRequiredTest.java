package com.jclinical.automation.domain.service;

import com.jclinical.automation.domain.model.AppointmentRequestResolvedEvent;
import com.jclinical.automation.domain.model.AppointmentRequestResolvedEvent.Outcome;
import com.jclinical.automation.domain.model.AvailableSlot;
import com.jclinical.automation.domain.model.Conversation;
import com.jclinical.automation.domain.model.ConversationState;
import com.jclinical.automation.domain.model.InboundMessage;
import com.jclinical.automation.domain.model.OutboundReply;
import com.jclinical.automation.domain.model.PatientNotification;
import com.jclinical.automation.domain.ports.out.AppointmentRequestPort;
import com.jclinical.automation.domain.service.ConversationServiceTest.FakeDoctors;
import com.jclinical.automation.domain.service.ConversationServiceTest.FakeInterpreter;
import com.jclinical.automation.domain.service.ConversationServiceTest.FakePatients;
import com.jclinical.automation.domain.service.ConversationServiceTest.FakeSlots;
import com.jclinical.automation.domain.service.ConversationServiceTest.InMemoryConversations;
import com.jclinical.automation.domain.service.ConversationServiceTest.MutableClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A1 (C-3): el chatbot nunca confirma una cita mientras el anticipo esta pendiente. Un resultado «pago
 * pendiente» (el medico acepto, o el paciente eligio una opcion) deja la conversacion esperando el pago, con
 * la solicitud viva para que la confirmacion posterior (A5) llegue a la misma conversacion.
 */
class ConversationPaymentRequiredTest {

    private static final String PHONE = "5215512345678";
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 24, 10, 0);
    private static final AvailableSlot OPTION = new AvailableSlot(NOW.plusDays(4).withHour(10), NOW.plusDays(4).withHour(11));

    private final UUID clinicId = UUID.randomUUID();
    private final UUID patientId = UUID.randomUUID();
    private final UUID doctorId = UUID.randomUUID();

    private final PayingRequests requests = new PayingRequests();
    private final InMemoryConversations conversations = new InMemoryConversations();
    private final MutableClock clock = new MutableClock(NOW);

    private ConversationService service;

    @BeforeEach
    void setUp() {
        FakePatients patients = new FakePatients();
        FakeDoctors doctors = new FakeDoctors();
        FakeSlots slots = new FakeSlots();
        service = new ConversationService(conversations, patients, doctors, slots, requests, new FakeInterpreter(),
                new ConversationNewPatientTest.FakeClinicInfo(), new NewPatientRegistration(conversations,
                new ConversationNewPatientTest.FakeRegistrations(), new ConversationNewPatientTest.InMemoryDrafts(), clock),
                clock);
        patients.add(PHONE, patientId, "Ana López");
        doctors.add(doctorId, "Dra. Beatriz Ramos");
        doctors.lastDoctor.put(patientId, doctorId);
        slots.add(doctorId, NOW.plusDays(1).withHour(10), NOW.plusDays(1).withHour(11));
    }

    @Test
    void whenTheDoctorAcceptsAndADepositIsDueThePatientIsToldAndNothingIsConfirmed() {
        Conversation waiting = waitForDoctor();

        PatientNotification notice = service.onRequestResolved(paymentRequired(waiting, 50_000L)).orElseThrow();

        String text = notice.reply().text();
        assertTrue(text.contains("anticipo"), text);
        assertTrue(text.contains("$500.00"), text);
        assertTrue(text.contains("Beatriz"), text);
        assertFalse(text.contains("confirmada") || text.contains("confirmó"), text);
        assertTrue(notice.reply().options().isEmpty());
        assertEquals(ConversationState.ESPERANDO_PAGO, current().state());
        assertEquals(waiting.requestId(), current().requestId(), "la solicitud sigue viva hasta el pago");
    }

    @Test
    void aRepeatedPaymentRequiredEventIsIgnored() {
        Conversation waiting = waitForDoctor();
        service.onRequestResolved(paymentRequired(waiting, 50_000L));

        assertTrue(service.onRequestResolved(paymentRequired(waiting, 50_000L)).isEmpty());
    }

    @Test
    void whileWaitingForPaymentTheConversationDoesNotExpireByInactivity() {
        Conversation waiting = waitForDoctor();
        service.onRequestResolved(paymentRequired(waiting, 50_000L));
        clock.advance(Duration.ofHours(2));

        OutboundReply reply = send("hola", null);

        assertTrue(reply.text().contains("anticipo"), reply.text());
        assertEquals(ConversationState.ESPERANDO_PAGO, current().state());
    }

    @Test
    void theBookingAfterThePaymentConfirmsToThePatient() {
        Conversation waiting = waitForDoctor();
        service.onRequestResolved(paymentRequired(waiting, 50_000L));

        PatientNotification notice = service.onRequestResolved(event(waiting, Outcome.BOOKED, null)).orElseThrow();

        assertTrue(notice.reply().text().contains("confirmada"), notice.reply().text());
        assertEquals(ConversationState.CERRADA, conversations.lastSaved.state());
    }

    @Test
    void anExpiredRequestThatWasWaitingForPaymentSaysTheDepositDidNotArrive() {
        Conversation waiting = waitForDoctor();
        service.onRequestResolved(paymentRequired(waiting, 50_000L));

        PatientNotification notice = service.onRequestResolved(new AppointmentRequestResolvedEvent(UUID.randomUUID(), clinicId,
                waiting.requestId(), waiting.id(), Outcome.EXPIRED, "Dra. Beatriz Ramos", NOW.plusDays(1).withHour(10),
                NOW.plusDays(1).withHour(11), null, List.of(), NOW, null, doctorId, 50_000L,
                Instant.parse("2026-09-24T16:30:00Z"))).orElseThrow();

        assertTrue(notice.reply().text().contains("anticipo"), notice.reply().text());
        assertEquals(ConversationState.MENU, current().state());
    }

    @Test
    void choosingAProposedOptionWithADepositDoesNotConfirmAndWaitsForPayment() {
        Conversation waiting = waitForDoctor();
        service.onRequestResolved(new AppointmentRequestResolvedEvent(UUID.randomUUID(), clinicId, waiting.requestId(),
                waiting.id(), Outcome.OPTIONS_PROPOSED, "Dra. Beatriz Ramos", NOW.plusDays(1).withHour(10),
                NOW.plusDays(1).withHour(11), null, List.of(OPTION), NOW));
        requests.depositRequired = true;

        OutboundReply reply = send(null, ConversationService.slotId(OPTION));

        assertEquals(List.of(OPTION), requests.chosen);
        assertTrue(reply.text().contains("anticipo"), reply.text());
        assertFalse(reply.text().contains("quedó confirmada"), reply.text());
        assertEquals(ConversationState.ESPERANDO_PAGO, current().state());
        assertEquals(waiting.requestId(), current().requestId());
        assertTrue(service.onRequestResolved(paymentRequired(current(), 50_000L)).isEmpty(),
                "el aviso del evento PAYMENT_REQUIRED ya se dio en la propia respuesta");
    }

    @Test
    void choosingAProposedOptionWithoutADepositStillConfirms() {
        Conversation waiting = waitForDoctor();
        service.onRequestResolved(new AppointmentRequestResolvedEvent(UUID.randomUUID(), clinicId, waiting.requestId(),
                waiting.id(), Outcome.OPTIONS_PROPOSED, "Dra. Beatriz Ramos", NOW.plusDays(1).withHour(10),
                NOW.plusDays(1).withHour(11), null, List.of(OPTION), NOW));

        OutboundReply reply = send(null, ConversationService.slotId(OPTION));

        assertTrue(reply.text().contains("confirmada"), reply.text());
        assertEquals(ConversationState.CERRADA, conversations.lastSaved.state());
    }

    // ---- utilidades -------------------------------------------------------------------------

    private Conversation waitForDoctor() {
        send("Hola", null);
        send(null, ConversationService.BOOK);
        OutboundReply slotList = send(null, ConversationService.LAST_DOCTOR);
        send(null, slotList.options().get(0).id());
        Conversation waiting = current();
        assertEquals(ConversationState.ESPERANDO_MEDICO, waiting.state());
        return waiting;
    }

    private AppointmentRequestResolvedEvent paymentRequired(Conversation waiting, long depositCents) {
        return new AppointmentRequestResolvedEvent(UUID.randomUUID(), clinicId, waiting.requestId(), waiting.id(),
                Outcome.PAYMENT_REQUIRED, "Dra. Beatriz Ramos", NOW.plusDays(1).withHour(10), NOW.plusDays(1).withHour(11),
                null, List.of(), NOW, UUID.randomUUID(), doctorId, depositCents, Instant.parse("2026-09-24T16:30:00Z"));
    }

    private AppointmentRequestResolvedEvent event(Conversation waiting, Outcome outcome, String reason) {
        return new AppointmentRequestResolvedEvent(UUID.randomUUID(), clinicId, waiting.requestId(), waiting.id(),
                outcome, "Dra. Beatriz Ramos", NOW.plusDays(1).withHour(10), NOW.plusDays(1).withHour(11), reason,
                List.of(), NOW);
    }

    private OutboundReply send(String text, String optionId) {
        List<OutboundReply> replies = service.handle(new InboundMessage(clinicId, PHONE, text, optionId, clock.now()));
        assertEquals(1, replies.size());
        return replies.get(0);
    }

    private Conversation current() {
        return conversations.findActive(clinicId, PHONE).orElseThrow();
    }

    /** Doble de AppointmentRequestPort: la eleccion devuelve «pago pendiente» cuando hay anticipo. */
    static final class PayingRequests implements AppointmentRequestPort {
        final List<AvailableSlot> chosen = new ArrayList<>();
        boolean depositRequired;

        @Override
        public UUID submit(NewAppointmentRequest request) {
            return UUID.randomUUID();
        }

        @Override
        public UUID chooseOption(UUID clinicId, UUID requestId, LocalDateTime start, LocalDateTime end) {
            return choose(clinicId, requestId, start, end).appointmentId();
        }

        @Override
        public ChoiceResult choose(UUID clinicId, UUID requestId, LocalDateTime start, LocalDateTime end) {
            chosen.add(new AvailableSlot(start, end));
            return depositRequired ? ChoiceResult.pendingPayment() : ChoiceResult.booked(UUID.randomUUID());
        }

        @Override
        public void declineOptions(UUID clinicId, UUID requestId) {
        }
    }
}
