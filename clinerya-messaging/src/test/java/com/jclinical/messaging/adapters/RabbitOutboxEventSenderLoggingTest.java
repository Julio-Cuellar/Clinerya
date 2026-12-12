package com.jclinical.messaging.adapters;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

/**
 * CLINYA-59 (B13, hallazgo C16) y B13b. Ningun evento registra su payload en INFO: el log solo lleva
 * la clave de ruteo y el id del evento. Los eventos de antifraude, de pagos y de WhatsApp llevan
 * montos, hashes del paciente, referencias de cobro o texto de pacientes; el payload solo puede
 * aparecer en DEBUG.
 *
 * <p>Se lee el nivel de cada evento de log con un appender en memoria porque, sin configuracion de
 * logging en las pruebas, la consola muestra tambien DEBUG y no distinguiria el nivel.
 */
class RabbitOutboxEventSenderLoggingTest {

    private static final UUID EVENT_ID = UUID.fromString("11111111-2222-3333-4444-555555555555");

    private record SensitivePayload(String patientHmac, long amountCents) {
        @Override
        public String toString() {
            return "SensitivePayload[patientHmac=" + patientHmac + ", amountCents=" + amountCents + "]";
        }
    }

    private record WhatsappPayload(String from, String text) {
        @Override
        public String toString() {
            return "WhatsappPayload[from=" + from + ", text=" + text + "]";
        }
    }

    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private final RabbitOutboxEventSender sender = new RabbitOutboxEventSender(rabbit, java.time.Duration.ofMillis(200));

    private final Logger senderLogger = (Logger) LoggerFactory.getLogger(RabbitOutboxEventSender.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private Level previousLevel;

    @BeforeEach
    void attachAppender() {
        // el broker confirma todo salvo que la prueba diga otra cosa
        doAnswer(invocation -> {
            invocation.getArgument(3, CorrelationData.class).getFuture()
                    .complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbit).convertAndSend(anyString(), anyString(), any(Object.class), any(CorrelationData.class));
        previousLevel = senderLogger.getLevel();
        senderLogger.setLevel(Level.DEBUG);
        appender.start();
        senderLogger.addAppender(appender);
    }

    @AfterEach
    void detachAppender() {
        senderLogger.detachAppender(appender);
        senderLogger.setLevel(previousLevel);
        appender.stop();
    }

    private String infoLog() {
        return messagesAt(Level.INFO);
    }

    private String debugLog() {
        return messagesAt(Level.DEBUG);
    }

    private String messagesAt(Level level) {
        List<ILoggingEvent> events = appender.list;
        StringBuilder sb = new StringBuilder();
        for (ILoggingEvent event : events) {
            if (event.getLevel() == level) {
                sb.append(event.getFormattedMessage()).append('\n');
            }
        }
        return sb.toString();
    }

    @Test
    void fraudEventsAreLoggedWithoutTheirPayload() {
        sender.send(EVENT_ID, "fraud.assessment.requested", new SensitivePayload("abc123hmac", 50000));

        assertTrue(infoLog().contains("fraud.assessment.requested"));
        assertTrue(infoLog().contains(EVENT_ID.toString()));
        assertFalse(infoLog().contains("abc123hmac"));
        assertFalse(infoLog().contains("50000"));
    }

    @Test
    void paymentEventsAreLoggedWithoutTheirPayload() {
        sender.send(EVENT_ID, "payment.codi.confirmed", new SensitivePayload("def456hmac", 125000));

        assertTrue(infoLog().contains("payment.codi.confirmed"));
        assertTrue(infoLog().contains(EVENT_ID.toString()));
        assertFalse(infoLog().contains("def456hmac"));
        assertFalse(infoLog().contains("125000"));
    }

    @Test
    void noEventLogsItsPayloadAtInfo() {
        sender.send(EVENT_ID, "appointment.scheduled", new SensitivePayload("ghi789", 1));

        assertTrue(infoLog().contains("appointment.scheduled"));
        assertTrue(infoLog().contains(EVENT_ID.toString()));
        assertFalse(infoLog().contains("ghi789"));
    }

    @Test
    void whatsappMessagesAreLoggedWithoutPatientText() {
        sender.send(EVENT_ID, "whatsapp.message.received",
                new WhatsappPayload("+5215512345678", "Tengo diabetes y necesito cita con el endocrino"));

        assertTrue(infoLog().contains("whatsapp.message.received"));
        assertTrue(infoLog().contains(EVENT_ID.toString()));
        assertFalse(infoLog().contains("diabetes"));
        assertFalse(infoLog().contains("+5215512345678"));
    }

    private String allLevels() {
        StringBuilder sb = new StringBuilder();
        for (ILoggingEvent event : appender.list) {
            sb.append(event.getLevel()).append(' ').append(event.getFormattedMessage()).append('\n');
            if (event.getThrowableProxy() != null) {
                sb.append(event.getThrowableProxy().getMessage()).append('\n');
            }
        }
        return sb.toString();
    }

    /** B15: el payload no se escribe a NINGUN nivel, tampoco en DEBUG ni TRACE. */
    @Test
    void payloadIsNeverLoggedAtAnyLevel() {
        senderLogger.setLevel(Level.TRACE);

        sender.send(EVENT_ID, "appointment.scheduled", new SensitivePayload("ghi789", 77777));

        assertFalse(allLevels().contains("ghi789"), allLevels());
        assertFalse(allLevels().contains("77777"), allLevels());
        assertTrue(allLevels().contains(EVENT_ID.toString()));
    }

    @Test
    void failedDeliveriesAreLoggedWithoutThePayloadAtAnyLevel() {
        senderLogger.setLevel(Level.TRACE);
        doAnswer(invocation -> {
            invocation.getArgument(3, CorrelationData.class).getFuture()
                    .complete(new CorrelationData.Confirm(false, "overflow"));
            return null;
        }).when(rabbit).convertAndSend(anyString(), anyString(), any(Object.class), any(CorrelationData.class));

        org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class,
                () -> sender.send(EVENT_ID, "payment.codi.confirmed", new SensitivePayload("secret-hmac-1", 4242)));

        assertFalse(allLevels().contains("secret-hmac-1"), allLevels());
        assertFalse(allLevels().contains("4242"), allLevels());
    }
}
