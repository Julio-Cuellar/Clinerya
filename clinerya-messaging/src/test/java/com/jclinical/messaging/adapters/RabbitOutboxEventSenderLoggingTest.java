package com.jclinical.messaging.adapters;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * CLINYA-59 (B13, hallazgo C16). Los eventos de antifraude y de pagos llevan montos, hashes del
 * paciente y referencias de cobro: el log solo registra la clave de ruteo y el id del evento.
 */
@ExtendWith(OutputCaptureExtension.class)
class RabbitOutboxEventSenderLoggingTest {

    private static final UUID EVENT_ID = UUID.fromString("11111111-2222-3333-4444-555555555555");

    private record SensitivePayload(String patientHmac, long amountCents) {
        @Override
        public String toString() {
            return "SensitivePayload[patientHmac=" + patientHmac + ", amountCents=" + amountCents + "]";
        }
    }

    private final RabbitOutboxEventSender sender = new RabbitOutboxEventSender(mock(RabbitTemplate.class));

    @Test
    void fraudEventsAreLoggedWithoutTheirPayload(CapturedOutput output) {
        sender.send(EVENT_ID, "fraud.assessment.requested", new SensitivePayload("abc123hmac", 50000));

        assertTrue(output.getOut().contains("fraud.assessment.requested"));
        assertTrue(output.getOut().contains(EVENT_ID.toString()));
        assertFalse(output.getOut().contains("abc123hmac"));
        assertFalse(output.getOut().contains("50000"));
    }

    @Test
    void paymentEventsAreLoggedWithoutTheirPayload(CapturedOutput output) {
        sender.send(EVENT_ID, "payment.codi.confirmed", new SensitivePayload("def456hmac", 125000));

        assertTrue(output.getOut().contains("payment.codi.confirmed"));
        assertTrue(output.getOut().contains(EVENT_ID.toString()));
        assertFalse(output.getOut().contains("def456hmac"));
        assertFalse(output.getOut().contains("125000"));
    }

    @Test
    void otherEventsKeepTheirCurrentLog(CapturedOutput output) {
        sender.send(EVENT_ID, "appointment.scheduled", new SensitivePayload("ghi789", 1));

        assertTrue(output.getOut().contains("appointment.scheduled"));
        assertTrue(output.getOut().contains(EVENT_ID.toString()));
        assertTrue(output.getOut().contains("ghi789"));
    }
}
