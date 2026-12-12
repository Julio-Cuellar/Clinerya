package com.jclinical.messaging.adapters;

import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.messaging.outbox.OutboxBrokerUnavailableException;
import com.jclinical.messaging.outbox.OutboxDeliveryException;
import com.jclinical.messaging.outbox.OutboxDeliveryException.Kind;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.AmqpIOException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.connection.CorrelationData.Confirm;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.MessageConversionException;

import java.io.IOException;
import java.net.ConnectException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * B15 / E14 / I5. {@code send} solo vuelve cuando el broker confirmo ESE mensaje (confirm correlacionado
 * por el id del evento) y no lo devolvio por falta de ruta: nack, return y timeout lanzan excepcion para
 * que el relay conserve la fila del outbox.
 */
class RabbitOutboxEventSenderConfirmTest {

    private static final UUID EVENT_ID = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final String KEY = DomainEventRoutingKeys.APPOINTMENT_SCHEDULED;
    private static final String SECRET = "diabetes-hmac-abc123";

    private record Payload(String patientHmac) {
    }

    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private final RabbitOutboxEventSender sender = new RabbitOutboxEventSender(rabbit, Duration.ofMillis(200));

    /** El broker "responde" lo que diga el escenario sobre el CorrelationData recibido. */
    private void brokerReplies(Consumer<CorrelationData> reply) {
        doAnswer(invocation -> {
            reply.accept(invocation.getArgument(3, CorrelationData.class));
            return null;
        }).when(rabbit).convertAndSend(eq(DomainEventRoutingKeys.DOMAIN_EVENTS_EXCHANGE), anyString(),
                any(Object.class), any(CorrelationData.class));
    }

    @Test
    void returnsNormallyOnlyAfterTheCorrelatedAck() {
        brokerReplies(cd -> cd.getFuture().complete(new Confirm(true, null)));
        Payload payload = new Payload(SECRET);

        sender.send(EVENT_ID, KEY, payload);

        verify(rabbit).convertAndSend(eq(DomainEventRoutingKeys.DOMAIN_EVENTS_EXCHANGE), eq(KEY), eq(payload),
                org.mockito.ArgumentMatchers.argThat((CorrelationData cd) -> EVENT_ID.toString().equals(cd.getId())));
    }

    @Test
    void aNackIsADeliveryFailure() {
        brokerReplies(cd -> cd.getFuture().complete(new Confirm(false, "queue overflow")));

        OutboxDeliveryException failure = assertThrows(OutboxDeliveryException.class,
                () -> sender.send(EVENT_ID, KEY, new Payload(SECRET)));

        assertEquals(Kind.NACK, failure.kind());
        assertFalse(failure.getMessage().contains(SECRET));
        assertTrue(failure.getMessage().contains(EVENT_ID.toString()));
    }

    @Test
    void anUnroutableReturnIsADeliveryFailureEvenIfTheBrokerThenAcks() {
        brokerReplies(cd -> {
            Message body = new Message(SECRET.getBytes(StandardCharsets.UTF_8));
            cd.setReturned(new ReturnedMessage(body, 312, "NO_ROUTE", DomainEventRoutingKeys.DOMAIN_EVENTS_EXCHANGE, KEY));
            cd.getFuture().complete(new Confirm(true, null));
        });

        OutboxDeliveryException failure = assertThrows(OutboxDeliveryException.class,
                () -> sender.send(EVENT_ID, KEY, new Payload(SECRET)));

        assertEquals(Kind.RETURNED, failure.kind());
        assertTrue(failure.getMessage().contains("NO_ROUTE"));
        assertFalse(failure.getMessage().contains(SECRET), "el cuerpo devuelto nunca viaja en el error");
    }

    @Test
    void aMissingConfirmTimesOut() {
        brokerReplies(cd -> {
            // el broker nunca responde
        });

        long start = System.nanoTime();
        OutboxDeliveryException failure = assertThrows(OutboxDeliveryException.class,
                () -> sender.send(EVENT_ID, KEY, new Payload(SECRET)));

        assertEquals(Kind.TIMEOUT, failure.kind());
        assertTrue(Duration.ofNanos(System.nanoTime() - start).toMillis() < 3000, "respeta el timeout configurado");
        assertFalse(failure.getMessage().contains(SECRET));
    }

    @Test
    void defaultConfirmTimeoutIsThreeSeconds() {
        assertEquals(Duration.ofSeconds(3), RabbitOutboxEventSender.DEFAULT_CONFIRM_TIMEOUT);
    }

    @Test
    void connectionProblemsAreReportedAsGlobalUnavailability() {
        doThrow(new AmqpConnectException(new ConnectException("refused " + SECRET))).when(rabbit)
                .convertAndSend(anyString(), anyString(), any(Object.class), any(CorrelationData.class));

        OutboxBrokerUnavailableException failure = assertThrows(OutboxBrokerUnavailableException.class,
                () -> sender.send(EVENT_ID, KEY, new Payload(SECRET)));

        assertFalse(failure.getMessage().contains(SECRET));
    }

    @Test
    void channelProblemsAreReportedAsGlobalUnavailability() {
        doThrow(new AmqpIOException(new IOException("channel closed"))).when(rabbit)
                .convertAndSend(anyString(), anyString(), any(Object.class), any(CorrelationData.class));

        assertThrows(OutboxBrokerUnavailableException.class, () -> sender.send(EVENT_ID, KEY, new Payload("x")));
    }

    @Test
    void aSerializationErrorIsAnEventSpecificFailureWithoutLeakingTheMessage() {
        doThrow(new MessageConversionException("no se puede convertir " + SECRET)).when(rabbit)
                .convertAndSend(anyString(), anyString(), any(Object.class), any(CorrelationData.class));

        OutboxDeliveryException failure = assertThrows(OutboxDeliveryException.class,
                () -> sender.send(EVENT_ID, KEY, new Payload(SECRET)));

        assertEquals(Kind.SEND_FAILED, failure.kind());
        assertFalse(failure.getMessage().contains(SECRET));
    }

    @Test
    void anInterruptedWaitIsGlobalUnavailabilityAndKeepsTheInterruptFlag() {
        brokerReplies(cd -> {
        });
        Thread.currentThread().interrupt();
        try {
            assertThrows(OutboxBrokerUnavailableException.class, () -> sender.send(EVENT_ID, KEY, new Payload("x")));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }
}
