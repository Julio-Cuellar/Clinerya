package com.jclinical.messaging;

import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.messaging.adapters.RabbitOutboxEventSender;
import com.jclinical.messaging.config.RabbitListenerRetryConfig;
import com.jclinical.messaging.config.RabbitTopologyConfig;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.support.ListenerExecutionFailedException;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.retry.interceptor.RetryOperationsInterceptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class RabbitMessagingConfigTest {

    @Test
    void publishesPayloadToDomainExchangeAndRoutingKey() {
        RabbitTemplate rabbit = mock(RabbitTemplate.class);
        // B15: send espera el confirm correlacionado; el doble del broker lo confirma.
        org.mockito.Mockito.doAnswer(invocation -> {
            invocation.getArgument(3, org.springframework.amqp.rabbit.connection.CorrelationData.class).getFuture()
                    .complete(new org.springframework.amqp.rabbit.connection.CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbit).convertAndSend(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(Object.class),
                org.mockito.ArgumentMatchers.any(org.springframework.amqp.rabbit.connection.CorrelationData.class));
        RabbitOutboxEventSender sender = new RabbitOutboxEventSender(rabbit);
        Object payload = new Object();

        sender.send(java.util.UUID.randomUUID(), "agenda.appointment.created", payload);

        verify(rabbit).convertAndSend(eq(DomainEventRoutingKeys.DOMAIN_EVENTS_EXCHANGE),
                eq("agenda.appointment.created"), same(payload),
                org.mockito.ArgumentMatchers.any(org.springframework.amqp.rabbit.connection.CorrelationData.class));
    }

    /**
     * Regresion: {@code RepublishMessageRecoverer} antepone {@code error.} a la clave por defecto y el exchange
     * {@code jclinical.dlx} es direct, asi que el mensaje agotado no llegaba a ninguna cola de errores y se perdia.
     */
    @Test
    void exhaustedMessageIsRepublishedToTheDeadLetterExchangeWithItsOriginalRoutingKey() {
        RabbitTemplate rabbit = mock(RabbitTemplate.class);
        org.mockito.Mockito.doAnswer(invocation -> {
            invocation.getArgument(3, org.springframework.amqp.rabbit.connection.CorrelationData.class).getFuture()
                    .complete(new org.springframework.amqp.rabbit.connection.CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbit).send(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(Message.class),
                org.mockito.ArgumentMatchers.any(org.springframework.amqp.rabbit.connection.CorrelationData.class));
        MessageProperties properties = new MessageProperties();
        properties.setReceivedRoutingKey(DomainEventRoutingKeys.BILLING_INVOICE_PAID);
        Message message = new Message("{}".getBytes(StandardCharsets.UTF_8), properties);

        RabbitListenerRetryConfig.deadLetterRecoverer(rabbit)
                .recover(message, new ListenerExecutionFailedException("fallo", new IllegalStateException("x")));

        verify(rabbit).send(eq(DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE),
                eq(DomainEventRoutingKeys.BILLING_INVOICE_PAID), same(message),
                org.mockito.ArgumentMatchers.any(org.springframework.amqp.rabbit.connection.CorrelationData.class));
    }

    @Test
    void declaresDurableExchangesAndConfiguresJsonRabbitTemplate() {
        RabbitTopologyConfig config = new RabbitTopologyConfig();
        TopicExchange domainExchange = config.domainEventsExchange();
        DirectExchange deadLetterExchange = config.domainEventsDeadLetterExchange();
        Jackson2JsonMessageConverter converter = config.jackson2JsonMessageConverter();
        ConnectionFactory connectionFactory = mock(ConnectionFactory.class);

        assertEquals(DomainEventRoutingKeys.DOMAIN_EVENTS_EXCHANGE, domainExchange.getName());
        assertTrue(domainExchange.isDurable());
        assertEquals(DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE, deadLetterExchange.getName());
        assertTrue(deadLetterExchange.isDurable());
        assertNotNull(converter);
        RabbitTemplate rabbit = config.rabbitTemplate(connectionFactory, converter);
        assertSame(connectionFactory, rabbit.getConnectionFactory());
        assertSame(converter, rabbit.getMessageConverter());
    }

    @Test
    void configuresListenerRetryInterceptorAndContainerFactory() {
        RabbitListenerRetryConfig config = new RabbitListenerRetryConfig();
        RabbitTemplate rabbit = mock(RabbitTemplate.class);
        RetryOperationsInterceptor retry = config.domainEventRetryInterceptor(rabbit);
        ConnectionFactory connectionFactory = mock(ConnectionFactory.class);
        Jackson2JsonMessageConverter converter = new Jackson2JsonMessageConverter();

        assertNotNull(retry);
        SimpleRabbitListenerContainerFactory factory = config.domainEventListenerContainerFactory(
                connectionFactory, converter, retry);
        assertSame(connectionFactory, ReflectionTestUtils.getField(factory, "connectionFactory"));
        assertSame(converter, ReflectionTestUtils.getField(factory, "messageConverter"));
        assertSame(retry, ((Object[]) ReflectionTestUtils.getField(factory, "adviceChain"))[0]);
        assertFalse((Boolean) ReflectionTestUtils.getField(factory, "defaultRequeueRejected"));
    }
}
