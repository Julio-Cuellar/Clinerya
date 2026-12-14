package com.jclinical.messaging.config;

import com.jclinical.core.events.DomainEventRoutingKeys;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.ImmediateRequeueAmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.connection.CorrelationData.Confirm;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.support.ListenerExecutionFailedException;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * Revision de {@code RabbitListenerRetryConfig} (B15): el recoverer original republicaba a la DLX sin
 * confirm ni mandatory y, si fallaba o no habia ruta, el mensaje se daba por procesado y se perdia. El
 * recoverer confirmado espera el confirm y, si no hay confirm/ruta, relanza para que el mensaje VUELVA a
 * su cola (nunca se pierde).
 */
class ConfirmedDeadLetterRecovererTest {

    private static final String SECRET = "paciente-con-diabetes";
    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);

    private Message message() {
        MessageProperties properties = new MessageProperties();
        properties.setReceivedRoutingKey(DomainEventRoutingKeys.BILLING_INVOICE_PAID);
        properties.setReceivedExchange(DomainEventRoutingKeys.DOMAIN_EVENTS_EXCHANGE);
        return new Message(SECRET.getBytes(StandardCharsets.UTF_8), properties);
    }

    private ConfirmedDeadLetterRecoverer recoverer() {
        return new ConfirmedDeadLetterRecoverer(rabbit, DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE, Duration.ofMillis(200));
    }

    private void brokerReplies(Consumer<CorrelationData> reply) {
        doAnswer(invocation -> {
            reply.accept(invocation.getArgument(3, CorrelationData.class));
            return null;
        }).when(rabbit).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));
    }

    private static ListenerExecutionFailedException failure() {
        return new ListenerExecutionFailedException("fallo", new IllegalStateException("x"));
    }

    @Test
    void republishesToTheDlxWithTheOriginalRoutingKeyAndWaitsForTheConfirm() {
        Message message = message();
        brokerReplies(cd -> cd.getFuture().complete(new Confirm(true, null)));

        recoverer().recover(message, failure());

        verify(rabbit).send(eq(DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE),
                eq(DomainEventRoutingKeys.BILLING_INVOICE_PAID), same(message), any(CorrelationData.class));
        assertEquals(DomainEventRoutingKeys.DOMAIN_EVENTS_EXCHANGE,
                message.getMessageProperties().getHeaders().get("x-original-exchange"));
        assertEquals(DomainEventRoutingKeys.BILLING_INVOICE_PAID,
                message.getMessageProperties().getHeaders().get("x-original-routingKey"));
    }

    @Test
    void aNackRequeuesTheMessageInsteadOfLosingIt() {
        brokerReplies(cd -> cd.getFuture().complete(new Confirm(false, "overflow")));

        assertThrows(ImmediateRequeueAmqpException.class, () -> recoverer().recover(message(), failure()));
    }

    @Test
    void aReturnBecauseTheDlxHasNoBindingRequeuesTheMessage() {
        brokerReplies(cd -> {
            cd.setReturned(new ReturnedMessage(message(), 312, "NO_ROUTE",
                    DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE, DomainEventRoutingKeys.BILLING_INVOICE_PAID));
            cd.getFuture().complete(new Confirm(true, null));
        });

        ImmediateRequeueAmqpException thrown =
                assertThrows(ImmediateRequeueAmqpException.class, () -> recoverer().recover(message(), failure()));

        assertFalse(String.valueOf(thrown.getMessage()).contains(SECRET));
    }

    @Test
    void aMissingConfirmRequeuesTheMessage() {
        brokerReplies(cd -> {
        });

        assertThrows(ImmediateRequeueAmqpException.class, () -> recoverer().recover(message(), failure()));
    }

    @Test
    void aBrokerErrorWhileRepublishingRequeuesTheMessageWithoutLoggingItsBody() {
        doThrow(new org.springframework.amqp.AmqpConnectException(new java.net.ConnectException("down"))).when(rabbit)
                .send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));

        ImmediateRequeueAmqpException thrown =
                assertThrows(ImmediateRequeueAmqpException.class, () -> recoverer().recover(message(), failure()));

        assertTrue(thrown.getMessage().contains(DomainEventRoutingKeys.BILLING_INVOICE_PAID));
        assertFalse(thrown.getMessage().contains(SECRET));
    }

    @Test
    void theStaticFactoryKeepsTheEmptyErrorRoutingKeyPrefix() {
        brokerReplies(cd -> cd.getFuture().complete(new Confirm(true, null)));

        RabbitListenerRetryConfig.deadLetterRecoverer(rabbit).recover(message(), failure());

        verify(rabbit).send(eq(DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE),
                eq(DomainEventRoutingKeys.BILLING_INVOICE_PAID), any(Message.class), any(CorrelationData.class));
    }
}
