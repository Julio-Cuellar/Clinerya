package com.jclinical.automation.infra.config;

import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.messaging.config.DomainEventsTopologyConfig;
import com.jclinical.messaging.topology.TopologyVerifier;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Declarable;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B15/E14: cada cola de consumidor de eventos de pago nace con {@code EventQueues.consumerQueue} (DLX = jclinical.dlx,
 * DLK = su clave) y {@code TopologyVerifier} confirma que la clave tiene cola enlazada y binding en el DLX (la DLQ
 * {@code payments.dlq} la declara {@code clinerya-messaging}: aqui no se declara otra).
 */
class AutomationPaymentTopologyTest {

    private static final Set<String> CONSUMED_KEYS = Set.of(DomainEventRoutingKeys.PAYMENT_CODI_ISSUED,
            DomainEventRoutingKeys.PAYMENT_CODI_SUSPENDED, DomainEventRoutingKeys.PAYMENT_CODI_FAILED,
            DomainEventRoutingKeys.PAYMENT_RETRY_REJECTED, DomainEventRoutingKeys.PAYMENT_CODI_CONFIRMED,
            DomainEventRoutingKeys.PAYMENT_CODI_RESEND_REQUESTED);

    private final AutomationRabbitConfig automation = new AutomationRabbitConfig();
    private final DomainEventsTopologyConfig shared = new DomainEventsTopologyConfig();
    private final TopicExchange domain = new TopicExchange(DomainEventRoutingKeys.DOMAIN_EVENTS_EXCHANGE, true, false);
    private final DirectExchange dlx = new DirectExchange(DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE, true, false);

    private List<Queue> queues() {
        return new ArrayList<>(List.of(automation.automationPaymentIssuedQueue(), automation.automationPaymentSuspendedQueue(),
                automation.automationPaymentFailedQueue(), automation.automationPaymentRetryRejectedQueue(),
                automation.automationPaymentConfirmedQueue(),
                automation.automationPaymentResendRequestedQueue(),
                shared.paymentsDeadLetterQueue()));
    }

    private List<Binding> bindings() {
        List<Binding> bindings = new ArrayList<>(List.of(
                automation.automationPaymentIssuedBinding(automation.automationPaymentIssuedQueue(), domain),
                automation.automationPaymentSuspendedBinding(automation.automationPaymentSuspendedQueue(), domain),
                automation.automationPaymentFailedBinding(automation.automationPaymentFailedQueue(), domain),
                automation.automationPaymentRetryRejectedBinding(automation.automationPaymentRetryRejectedQueue(), domain),
                automation.automationPaymentConfirmedBinding(automation.automationPaymentConfirmedQueue(), domain),
                automation.automationPaymentResendRequestedBinding(automation.automationPaymentResendRequestedQueue(), domain)));
        for (Declarable declarable : shared.paymentsDeadLetterBindings(shared.paymentsDeadLetterQueue(), dlx)
                .getDeclarables()) {
            bindings.add((Binding) declarable);
        }
        return bindings;
    }

    @Test
    void theConsumerQueuesPassTheTopologyVerifier() {
        List<String> violations = TopologyVerifier.violations(queues(), bindings(), CONSUMED_KEYS);

        assertTrue(violations.isEmpty(), String.join("\n", violations));
    }

    @Test
    void eachQueueDeadLettersIntoItsOwnKey() {
        for (Queue queue : queues().subList(0, 5)) {
            assertEquals(DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE, queue.getArguments().get("x-dead-letter-exchange"));
            String key = (String) queue.getArguments().get("x-dead-letter-routing-key");
            assertTrue(CONSUMED_KEYS.contains(key), key);
        }
    }

    @Test
    void resendQueueDeadLettersWithTheResendRoutingKey() {
        Queue queue = automation.automationPaymentResendRequestedQueue();
        assertEquals(DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE, queue.getArguments().get("x-dead-letter-exchange"));
        assertEquals(DomainEventRoutingKeys.PAYMENT_CODI_RESEND_REQUESTED,
                queue.getArguments().get("x-dead-letter-routing-key"));
    }
}
