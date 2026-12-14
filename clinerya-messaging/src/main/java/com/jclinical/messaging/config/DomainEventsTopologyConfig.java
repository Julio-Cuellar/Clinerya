package com.jclinical.messaging.config;

import com.jclinical.messaging.topology.DomainEventRoutingInventory;
import com.jclinical.messaging.topology.DomainEventsTopologyNames;
import com.jclinical.messaging.topology.EventQueues;
import com.jclinical.messaging.topology.NewEventRoutingKeys;
import org.springframework.amqp.core.Declarable;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.List;

/**
 * Topologia compartida de B15/E14. Declara (1) el buzon {@code domain.unconsumed} con bindings explicitos
 * para cada routing key sin consumidor, de modo que activar {@code mandatory} no devuelva (ni bloquee) esos
 * eventos, y (2) las DLQ {@code payments.dlq} y {@code domain.events.dlq} con un binding en
 * {@code jclinical.dlx} para cada routing key nueva. Las colas de consumidor de las claves nuevas las declaran
 * B6/B9/A4/K5 con {@link EventQueues#consumerQueue}.
 */
@Configuration
public class DomainEventsTopologyConfig {

    @Bean
    public Queue domainUnconsumedQueue() {
        return QueueBuilder.durable(DomainEventsTopologyNames.UNCONSUMED_QUEUE)
                .withArgument("x-message-ttl", DomainEventsTopologyNames.UNCONSUMED_TTL_MS)
                .withArgument("x-max-length", DomainEventsTopologyNames.UNCONSUMED_MAX_LENGTH)
                .build();
    }

    @Bean
    public Declarables domainUnconsumedBindings(Queue domainUnconsumedQueue, TopicExchange domainEventsExchange) {
        List<Declarable> bindings = new ArrayList<>();
        for (String key : DomainEventRoutingInventory.UNCONSUMED) {
            bindings.add(EventQueues.bindToDomainEvents(domainUnconsumedQueue, domainEventsExchange, key));
        }
        return new Declarables(bindings);
    }

    @Bean
    public Queue paymentsDeadLetterQueue() {
        return QueueBuilder.durable(DomainEventsTopologyNames.PAYMENTS_DLQ).build();
    }

    @Bean
    public Declarables paymentsDeadLetterBindings(Queue paymentsDeadLetterQueue,
                                                  DirectExchange domainEventsDeadLetterExchange) {
        return deadLetterBindings(paymentsDeadLetterQueue, domainEventsDeadLetterExchange, NewEventRoutingKeys.PAYMENTS);
    }

    @Bean
    public Queue domainEventsDeadLetterQueue() {
        return QueueBuilder.durable(DomainEventsTopologyNames.DOMAIN_EVENTS_DLQ).build();
    }

    @Bean
    public Declarables domainEventsDeadLetterBindings(Queue domainEventsDeadLetterQueue,
                                                      DirectExchange domainEventsDeadLetterExchange) {
        return deadLetterBindings(domainEventsDeadLetterQueue, domainEventsDeadLetterExchange, NewEventRoutingKeys.OTHER);
    }

    private static Declarables deadLetterBindings(Queue queue, DirectExchange dlx, Iterable<String> keys) {
        List<Declarable> bindings = new ArrayList<>();
        for (String key : keys) {
            bindings.add(EventQueues.bindToDeadLetterExchange(queue, dlx, key));
        }
        return new Declarables(bindings);
    }
}
