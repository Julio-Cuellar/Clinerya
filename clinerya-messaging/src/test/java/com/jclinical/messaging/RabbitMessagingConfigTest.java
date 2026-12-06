package com.jclinical.messaging;

import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.messaging.adapters.RabbitDomainEventPublisher;
import com.jclinical.messaging.config.RabbitListenerRetryConfig;
import com.jclinical.messaging.config.RabbitTopologyConfig;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.retry.interceptor.RetryOperationsInterceptor;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class RabbitMessagingConfigTest {

    @Test
    void publishesPayloadToDomainExchangeAndRoutingKey() {
        RabbitTemplate rabbit = mock(RabbitTemplate.class);
        RabbitDomainEventPublisher publisher = new RabbitDomainEventPublisher(rabbit);
        Object payload = new Object();

        publisher.publish("agenda.appointment.created", payload);

        verify(rabbit).convertAndSend(DomainEventRoutingKeys.DOMAIN_EVENTS_EXCHANGE,
                "agenda.appointment.created", payload);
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
