package com.jclinical.automation.infra.adapters.in.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.automation.domain.model.AppointmentRequestResolvedEvent;
import com.jclinical.automation.domain.model.AppointmentRequestResolvedEvent.Outcome;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.support.converter.JacksonUtils;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A1 / R-07: los mensajes antiguos del outbox (sin holdId, doctorStaffId, depositCents ni validUntil) se
 * deserializan con los campos nuevos en null y jamas se interpretan como una exigencia de pago: solo el
 * outcome PAYMENT_REQUIRED con sus campos obliga a Payments a crear un intent. Se usa el mismo
 * ObjectMapper que usa por omision el convertidor de RabbitMQ de la aplicacion (Jackson2JsonMessageConverter).
 */
class AppointmentRequestResolvedEventCompatibilityTest {

    private final ObjectMapper mapper = JacksonUtils.enhancedObjectMapper();

    private static final String OLD_MESSAGE = """
            {"eventId":"11111111-1111-1111-1111-111111111111","clinicId":"22222222-2222-2222-2222-222222222222",
             "requestId":"33333333-3333-3333-3333-333333333333","conversationId":"44444444-4444-4444-4444-444444444444",
             "outcome":"BOOKED","doctorName":"Dra. B","start":"2026-09-29T10:00:00","end":"2026-09-29T10:30:00",
             "reason":null,"options":[],"occurredAt":"2026-09-28T08:00:00"}
            """;

    @Test
    void anOldMessageWithoutTheNewFieldsDeserializesWithNulls() throws Exception {
        AppointmentRequestResolvedEvent event = mapper.readValue(OLD_MESSAGE, AppointmentRequestResolvedEvent.class);

        assertEquals(Outcome.BOOKED, event.outcome());
        assertNull(event.holdId());
        assertNull(event.doctorStaffId());
        assertNull(event.depositCents());
        assertNull(event.validUntil());
        assertEquals(LocalDateTime.of(2026, 9, 29, 10, 0), event.start());
    }

    @Test
    void anOldMessageIsNeverAPaymentRequirement() throws Exception {
        AppointmentRequestResolvedEvent event = mapper.readValue(OLD_MESSAGE, AppointmentRequestResolvedEvent.class);

        assertTrue(event.outcome() != Outcome.PAYMENT_REQUIRED && event.depositCents() == null);
        assertEquals(false, event.requiresPayment(), "sin outcome ni campos nuevos nunca se crea un intent por defecto");
    }

    @Test
    void thePaymentRequiredContractRoundTripsWithAllItsFields() throws Exception {
        UUID holdId = UUID.randomUUID();
        UUID doctorId = UUID.randomUUID();
        AppointmentRequestResolvedEvent sent = new AppointmentRequestResolvedEvent(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), Outcome.PAYMENT_REQUIRED, "Dra. B",
                LocalDateTime.of(2026, 9, 29, 10, 0), LocalDateTime.of(2026, 9, 29, 10, 30), null, List.of(),
                LocalDateTime.of(2026, 9, 28, 8, 0), holdId, doctorId, 50_000L, Instant.parse("2026-09-28T14:30:00Z"));

        AppointmentRequestResolvedEvent received = mapper.readValue(mapper.writeValueAsString(sent),
                AppointmentRequestResolvedEvent.class);

        assertEquals(sent, received);
        assertEquals(holdId, received.holdId());
        assertEquals(doctorId, received.doctorStaffId());
        assertEquals(50_000L, received.depositCents());
        assertEquals(Instant.parse("2026-09-28T14:30:00Z"), received.validUntil());
        assertTrue(received.requiresPayment());
    }

    @Test
    void thePaymentRequiredOutcomeWithoutItsFieldsIsNotAnActionablePaymentRequest() throws Exception {
        AppointmentRequestResolvedEvent incomplete = mapper.readValue(
                OLD_MESSAGE.replace("\"BOOKED\"", "\"PAYMENT_REQUIRED\""), AppointmentRequestResolvedEvent.class);

        assertEquals(Outcome.PAYMENT_REQUIRED, incomplete.outcome());
        assertEquals(false, incomplete.requiresPayment(), "faltan holdId/depositCents/validUntil: no se cobra por defecto");
    }

    @Test
    void theEventDoesNotSerializeAnyPatientIdentifier() throws Exception {
        AppointmentRequestResolvedEvent sent = new AppointmentRequestResolvedEvent(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), Outcome.PAYMENT_REQUIRED, "Dra. B", null, null, null, List.of(),
                LocalDateTime.of(2026, 9, 28, 8, 0), UUID.randomUUID(), UUID.randomUUID(), 1L, Instant.now());

        String json = mapper.writeValueAsString(sent);

        assertTrue(!json.contains("patient"), json);
    }
}
