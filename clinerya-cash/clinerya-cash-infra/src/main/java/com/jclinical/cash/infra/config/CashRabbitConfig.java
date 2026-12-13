package com.jclinical.cash.infra.config;

import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.messaging.topology.EventQueues;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Cola propia de Cash para registrar el anticipo cuando Payments confirma un cobro (H4, B10). */
@Configuration
public class CashRabbitConfig {

    public static final String PAYMENT_CONFIRMED_QUEUE = "cash.payment.codi.confirmed";

    @Bean
    public Queue cashPaymentConfirmedQueue() {
        return EventQueues.consumerQueue(PAYMENT_CONFIRMED_QUEUE, DomainEventRoutingKeys.PAYMENT_CODI_CONFIRMED);
    }

    @Bean
    public Binding cashPaymentConfirmedBinding(Queue cashPaymentConfirmedQueue, TopicExchange domainEventsExchange) {
        return EventQueues.bindToDomainEvents(cashPaymentConfirmedQueue, domainEventsExchange,
                DomainEventRoutingKeys.PAYMENT_CODI_CONFIRMED);
    }
}
