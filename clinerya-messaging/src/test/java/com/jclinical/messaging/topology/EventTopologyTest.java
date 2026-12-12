package com.jclinical.messaging.topology;

import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.messaging.config.DomainEventsTopologyConfig;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Binding.DestinationType;
import org.springframework.amqp.core.Declarable;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * E14 / R-01 / IT-12a (parte sin broker): el buzon {@code domain.unconsumed}, las DLQ de los eventos
 * nuevos y la verificacion de que cada routing key nueva tiene su cola con DLX y su binding en
 * {@code jclinical.dlx}.
 */
class EventTopologyTest {

    private final DomainEventsTopologyConfig config = new DomainEventsTopologyConfig();
    private final TopicExchange domainExchange = new TopicExchange(DomainEventRoutingKeys.DOMAIN_EVENTS_EXCHANGE, true, false);
    private final org.springframework.amqp.core.DirectExchange dlx =
            new org.springframework.amqp.core.DirectExchange(DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE, true, false);

    private static List<Binding> bindingsOf(Declarables declarables) {
        List<Binding> out = new ArrayList<>();
        for (Declarable declarable : declarables.getDeclarables()) {
            if (declarable instanceof Binding binding) {
                out.add(binding);
            }
        }
        return out;
    }

    // ---- domain.unconsumed ----

    @Test
    void unconsumedMailboxIsDurableWithSevenDayTtlAndABoundedLength() {
        Queue queue = config.domainUnconsumedQueue();

        assertEquals("domain.unconsumed", queue.getName());
        assertTrue(queue.isDurable());
        assertFalse(queue.isAutoDelete());
        assertEquals(7L * 24 * 60 * 60 * 1000, ((Number) queue.getArguments().get("x-message-ttl")).longValue());
        assertTrue(((Number) queue.getArguments().get("x-max-length")).longValue() > 0);
    }

    @Test
    void everyUnconsumedKeyIsBoundExplicitlyToTheMailbox() {
        Declarables declarables = config.domainUnconsumedBindings(config.domainUnconsumedQueue(), domainExchange);

        Set<String> bound = bindingsOf(declarables).stream().map(Binding::getRoutingKey).collect(Collectors.toSet());
        assertEquals(DomainEventRoutingInventory.UNCONSUMED, bound);
        for (Binding binding : bindingsOf(declarables)) {
            assertEquals("domain.unconsumed", binding.getDestination());
            assertEquals(DestinationType.QUEUE, binding.getDestinationType());
            assertEquals(DomainEventRoutingKeys.DOMAIN_EVENTS_EXCHANGE, binding.getExchange());
            assertFalse(binding.getRoutingKey().contains("#") || binding.getRoutingKey().contains("*"),
                    "bindings explicitos, sin comodines ni alternate-exchange");
        }
    }

    // ---- DLQ de los eventos nuevos ----

    @Test
    void newPaymentKeysDeadLetterIntoThePaymentsDlq() {
        Queue dlq = config.paymentsDeadLetterQueue();
        Declarables declarables = config.paymentsDeadLetterBindings(dlq, dlx);

        assertEquals("payments.dlq", dlq.getName());
        assertTrue(dlq.isDurable());
        assertEquals(NewEventRoutingKeys.PAYMENTS,
                bindingsOf(declarables).stream().map(Binding::getRoutingKey).collect(Collectors.toSet()));
        for (Binding binding : bindingsOf(declarables)) {
            assertEquals(DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE, binding.getExchange());
            assertEquals("payments.dlq", binding.getDestination());
        }
    }

    @Test
    void fraudAndBookingFailedKeysDeadLetterIntoTheDomainEventsDlq() {
        Queue dlq = config.domainEventsDeadLetterQueue();
        Declarables declarables = config.domainEventsDeadLetterBindings(dlq, dlx);

        assertEquals("domain.events.dlq", dlq.getName());
        assertEquals(NewEventRoutingKeys.OTHER,
                bindingsOf(declarables).stream().map(Binding::getRoutingKey).collect(Collectors.toSet()));
    }

    // ---- fabrica de colas de consumidor y verificador ----

    private record Topology(List<Queue> queues, List<Binding> bindings) {
    }

    /** Topologia correcta que B6/B9/A4 deberian declarar con la fabrica compartida. */
    private Topology correctTopologyForAllNewKeys() {
        List<Queue> queues = new ArrayList<>();
        List<Binding> bindings = new ArrayList<>();
        for (String key : NewEventRoutingKeys.all()) {
            Queue queue = EventQueues.consumerQueue("test." + key, key);
            queues.add(queue);
            bindings.add(EventQueues.bindToDomainEvents(queue, domainExchange, key));
        }
        queues.add(config.paymentsDeadLetterQueue());
        queues.add(config.domainEventsDeadLetterQueue());
        bindings.addAll(bindingsOf(config.paymentsDeadLetterBindings(config.paymentsDeadLetterQueue(), dlx)));
        bindings.addAll(bindingsOf(config.domainEventsDeadLetterBindings(config.domainEventsDeadLetterQueue(), dlx)));
        return new Topology(queues, bindings);
    }

    @Test
    void theConsumerQueueFactoryDeclaresTheDlxArguments() {
        Queue queue = EventQueues.consumerQueue("automation.payment.codi.issued", "payment.codi.issued");

        assertTrue(queue.isDurable());
        assertEquals(DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE, queue.getArguments().get("x-dead-letter-exchange"));
        assertEquals("payment.codi.issued", queue.getArguments().get("x-dead-letter-routing-key"));
    }

    @Test
    void everyNewRoutingKeyHasAQueueWithDlxAndABindingInTheDlx() {
        Topology topology = correctTopologyForAllNewKeys();

        List<String> violations = TopologyVerifier.violations(topology.queues(), topology.bindings(), NewEventRoutingKeys.all());

        assertTrue(violations.isEmpty(), violations.toString());
    }

    @Test
    void flagsAKeyWithoutAnyQueueBound() {
        Topology topology = correctTopologyForAllNewKeys();
        topology.bindings().removeIf(b -> "payment.codi.issued".equals(b.getRoutingKey())
                && DomainEventRoutingKeys.DOMAIN_EVENTS_EXCHANGE.equals(b.getExchange()));

        List<String> violations = TopologyVerifier.violations(topology.queues(), topology.bindings(), NewEventRoutingKeys.all());

        assertEquals(1, violations.size(), violations.toString());
        assertTrue(violations.get(0).contains("payment.codi.issued"));
    }

    @Test
    void flagsAConsumerQueueWithoutDeadLetterExchange() {
        Topology topology = correctTopologyForAllNewKeys();
        Queue bare = new Queue("bare.queue", true);
        topology.queues().add(bare);
        topology.bindings().add(EventQueues.bindToDomainEvents(bare, domainExchange, "payment.retry.requested"));

        List<String> violations = TopologyVerifier.violations(topology.queues(), topology.bindings(), NewEventRoutingKeys.all());

        assertEquals(1, violations.size(), violations.toString());
        assertTrue(violations.get(0).contains("bare.queue"));
        assertTrue(violations.get(0).contains("x-dead-letter-exchange"));
    }

    @Test
    void flagsADeadLetterRoutingKeyThatDoesNotMatch() {
        Topology topology = correctTopologyForAllNewKeys();
        Queue wrong = org.springframework.amqp.core.QueueBuilder.durable("wrong.queue")
                .withArgument("x-dead-letter-exchange", DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", "otra.clave")
                .build();
        topology.queues().add(wrong);
        topology.bindings().add(EventQueues.bindToDomainEvents(wrong, domainExchange, "fraud.assessment.completed"));

        List<String> violations = TopologyVerifier.violations(topology.queues(), topology.bindings(), NewEventRoutingKeys.all());

        assertEquals(1, violations.size(), violations.toString());
        assertTrue(violations.get(0).contains("wrong.queue"));
    }

    @Test
    void flagsAKeyWhoseDeadLettersHaveNoQueueBoundInTheDlx() {
        Topology topology = correctTopologyForAllNewKeys();
        topology.bindings().removeIf(b -> "payment.codi.failed".equals(b.getRoutingKey())
                && DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE.equals(b.getExchange()));

        List<String> violations = TopologyVerifier.violations(topology.queues(), topology.bindings(), NewEventRoutingKeys.all());

        assertEquals(1, violations.size(), violations.toString());
        assertTrue(violations.get(0).contains("payment.codi.failed"));
        assertTrue(violations.get(0).contains(DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE));
    }

    @Test
    void theUnconsumedMailboxNeedsNoDeadLetterExchange() {
        List<Queue> queues = new ArrayList<>(List.of(config.domainUnconsumedQueue()));
        List<Binding> bindings = new ArrayList<>(bindingsOf(config.domainUnconsumedBindings(config.domainUnconsumedQueue(), domainExchange)));
        // sin binding en el DLX para la clave: el buzon es un sumidero temporal, no un consumidor
        List<String> violations = TopologyVerifier.violations(queues, bindings,
                Set.of(DomainEventRoutingKeys.APPOINTMENT_CONFIRMED));

        assertTrue(violations.isEmpty(), violations.toString());
    }
}
