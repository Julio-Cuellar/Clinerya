package com.jclinical.payments.infra.config;

import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.messaging.config.DomainEventsTopologyConfig;
import com.jclinical.messaging.config.RabbitTopologyConfig;
import com.jclinical.messaging.topology.TopologyVerifier;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Declarable;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.retry.interceptor.RetryOperationsInterceptor;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * B11: topologia de consumidor de Payments, sin broker. Se carga junto con la topologia compartida de
 * {@code clinerya-messaging} (exchange, DLX y DLQ {@code payments.dlq}/{@code domain.events.dlq}) para comprobar que
 * las dos colas cumplen {@link TopologyVerifier} y que Payments NO declara una DLQ propia para esas claves.
 */
class PaymentsRabbitConfigTest {

    private record Topology(List<Queue> queues, List<Binding> bindings) {
    }

    private static Topology load() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.registerBean(ConnectionFactory.class, () -> mock(ConnectionFactory.class));
            context.registerBean(Jackson2JsonMessageConverter.class, () -> mock(Jackson2JsonMessageConverter.class));
            context.registerBean(RetryOperationsInterceptor.class, () -> mock(RetryOperationsInterceptor.class));
            context.register(RabbitTopologyConfig.class, DomainEventsTopologyConfig.class, PaymentsRabbitConfig.class);
            context.refresh();
            List<Queue> queues = new ArrayList<>(context.getBeansOfType(Queue.class).values());
            List<Binding> bindings = new ArrayList<>(context.getBeansOfType(Binding.class).values());
            for (Declarables declarables : context.getBeansOfType(Declarables.class).values()) {
                for (Declarable declarable : declarables.getDeclarables()) {
                    if (declarable instanceof Binding binding) {
                        bindings.add(binding);
                    } else if (declarable instanceof Queue queue) {
                        queues.add(queue);
                    }
                }
            }
            return new Topology(queues, bindings);
        }
    }

    private static Queue queue(Topology topology, String name) {
        return topology.queues().stream().filter(q -> q.getName().equals(name)).findFirst().orElseThrow();
    }

    @Test
    void theQueueNamesAreTheDocumentedOnes() {
        assertEquals("payments.booking.failed", PaymentsRabbitConfig.BOOKING_FAILED_QUEUE);
        assertEquals("payments.retry.requested", PaymentsRabbitConfig.RETRY_REQUESTED_QUEUE);
        assertEquals("payments.request.resolved", PaymentsRabbitConfig.REQUEST_RESOLVED_QUEUE);
    }

    @Test
    void requestResolvedQueueIsItsOwnQueueBoundToTheResolvedKeyAndDeadLettersIntoIt() {
        Topology topology = load();

        Queue queue = queue(topology, PaymentsRabbitConfig.REQUEST_RESOLVED_QUEUE);

        assertTrue(queue.isDurable());
        assertEquals(DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE, queue.getArguments().get("x-dead-letter-exchange"));
        assertEquals(DomainEventRoutingKeys.APPOINTMENT_REQUEST_RESOLVED,
                queue.getArguments().get("x-dead-letter-routing-key"));
        assertTrue(topology.bindings().stream().anyMatch(b ->
                DomainEventRoutingKeys.DOMAIN_EVENTS_EXCHANGE.equals(b.getExchange())
                        && PaymentsRabbitConfig.REQUEST_RESOLVED_QUEUE.equals(b.getDestination())
                        && DomainEventRoutingKeys.APPOINTMENT_REQUEST_RESOLVED.equals(b.getRoutingKey())));
    }

    @Test
    void bookingFailedQueueIsBoundToItsKeyAndDeadLettersIntoItsOwnKey() {
        Topology topology = load();

        Queue queue = queue(topology, PaymentsRabbitConfig.BOOKING_FAILED_QUEUE);

        assertTrue(queue.isDurable());
        assertEquals(DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE, queue.getArguments().get("x-dead-letter-exchange"));
        assertEquals(DomainEventRoutingKeys.APPOINTMENT_BOOKING_FAILED,
                queue.getArguments().get("x-dead-letter-routing-key"));
        assertTrue(topology.bindings().stream().anyMatch(b ->
                DomainEventRoutingKeys.DOMAIN_EVENTS_EXCHANGE.equals(b.getExchange())
                        && PaymentsRabbitConfig.BOOKING_FAILED_QUEUE.equals(b.getDestination())
                        && DomainEventRoutingKeys.APPOINTMENT_BOOKING_FAILED.equals(b.getRoutingKey())));
    }

    @Test
    void retryRequestedQueueIsBoundToItsKeyAndDeadLettersIntoItsOwnKey() {
        Topology topology = load();

        Queue queue = queue(topology, PaymentsRabbitConfig.RETRY_REQUESTED_QUEUE);

        assertTrue(queue.isDurable());
        assertEquals(DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE, queue.getArguments().get("x-dead-letter-exchange"));
        assertEquals(DomainEventRoutingKeys.PAYMENT_RETRY_REQUESTED,
                queue.getArguments().get("x-dead-letter-routing-key"));
        assertTrue(topology.bindings().stream().anyMatch(b ->
                DomainEventRoutingKeys.DOMAIN_EVENTS_EXCHANGE.equals(b.getExchange())
                        && PaymentsRabbitConfig.RETRY_REQUESTED_QUEUE.equals(b.getDestination())
                        && DomainEventRoutingKeys.PAYMENT_RETRY_REQUESTED.equals(b.getRoutingKey())));
    }

    @Test
    void bothKeysPassTheSharedTopologyVerifier() {
        Topology topology = load();

        List<String> violations = TopologyVerifier.violations(topology.queues(), topology.bindings(),
                Set.of(DomainEventRoutingKeys.APPOINTMENT_BOOKING_FAILED, DomainEventRoutingKeys.PAYMENT_RETRY_REQUESTED));

        assertTrue(violations.isEmpty(), String.join("\n", violations));
    }

    @Test
    void paymentsDeclaresNoDeadLetterQueueOfItsOwn() {
        Topology topology = load();

        Map<String, Long> dlqs = new java.util.TreeMap<>();
        for (Queue queue : topology.queues()) {
            if (queue.getName().endsWith(".dlq")) {
                dlqs.merge(queue.getName(), 1L, Long::sum);
            }
        }

        // Solo las DLQ compartidas de clinerya-messaging, cada una declarada una sola vez.
        assertEquals(Map.of("payments.dlq", 1L, "domain.events.dlq", 1L), dlqs);
    }
}
