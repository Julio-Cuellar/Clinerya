package com.jclinical.app.messaging;

import com.jclinical.accounting.infra.config.AccountingRabbitConfig;
import com.jclinical.automation.infra.config.AutomationRabbitConfig;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.integrations.infra.config.IntegrationsRabbitConfig;
import com.jclinical.inventory.infra.config.InventoryRabbitConfig;
import com.jclinical.messaging.config.DomainEventsTopologyConfig;
import com.jclinical.messaging.config.RabbitTopologyConfig;
import com.jclinical.messaging.topology.DomainEventRoutingInventory;
import com.jclinical.messaging.topology.DomainEventsTopologyNames;
import com.jclinical.messaging.topology.TopologyVerifier;
import com.jclinical.notifications.infra.config.NotificationsRabbitConfig;
import com.jclinical.payments.infra.config.PaymentsRabbitConfig;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Declarable;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * IT-12a (parte E14, sin broker): carga la topologia REAL de todos los modulos (messaging, accounting,
 * automation, integrations, inventory, notifications, payments) y verifica, antes de activar {@code mandatory} (R-01),
 * que TODA constante de {@link DomainEventRoutingKeys} tiene al menos una cola enlazada, que el inventario de
 * {@code clinerya-messaging} coincide con lo que de verdad declaran los modulos, y que toda cola de
 * consumidor declara su DLX con binding en {@code jclinical.dlx}.
 */
class DomainEventTopologyTest {

    private record Topology(List<Queue> queues, List<Binding> bindings) {
    }

    private static Topology load() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.registerBean(ConnectionFactory.class, () -> mock(ConnectionFactory.class));
            // PaymentsRabbitConfig (intake H3) pide el interceptor de reintentos que en la app real aporta RabbitListenerRetryConfig.
            context.registerBean(org.springframework.retry.interceptor.RetryOperationsInterceptor.class,
                    () -> mock(org.springframework.retry.interceptor.RetryOperationsInterceptor.class));
            context.register(RabbitTopologyConfig.class, DomainEventsTopologyConfig.class, AccountingRabbitConfig.class,
                    AutomationRabbitConfig.class, IntegrationsRabbitConfig.class, InventoryRabbitConfig.class,
                    com.jclinical.cash.infra.config.CashRabbitConfig.class, NotificationsRabbitConfig.class, PaymentsRabbitConfig.class);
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

    private static Set<String> allConstants() throws IllegalAccessException {
        Set<String> keys = new TreeSet<>();
        for (Field field : DomainEventRoutingKeys.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == String.class
                    && !field.getName().endsWith("_EXCHANGE")) {
                keys.add((String) field.get(null));
            }
        }
        return keys;
    }

    private static Set<String> boundTo(Topology topology, String key) {
        Set<String> queues = new TreeSet<>();
        for (Binding binding : topology.bindings()) {
            if (DomainEventRoutingKeys.DOMAIN_EVENTS_EXCHANGE.equals(binding.getExchange())
                    && key.equals(binding.getRoutingKey())) {
                queues.add(binding.getDestination());
            }
        }
        return queues;
    }

    @Test
    void everyRoutingKeyConstantHasAtLeastOneBoundQueue() throws IllegalAccessException {
        Topology topology = load();
        Set<String> unbound = new TreeSet<>();
        for (String key : allConstants()) {
            if (boundTo(topology, key).isEmpty()) {
                unbound.add(key);
            }
        }

        assertTrue(unbound.isEmpty(), "Routing keys sin cola enlazada (se devolverian con mandatory): " + unbound);
    }

    @Test
    void theInventoryMatchesWhatTheModulesActuallyDeclare() {
        Topology topology = load();

        for (String key : DomainEventRoutingInventory.CONSUMED.keySet()) {
            Set<String> queues = boundTo(topology, key);
            queues.remove(DomainEventsTopologyNames.UNCONSUMED_QUEUE);
            assertTrue(!queues.isEmpty(), "El inventario dice que '" + key + "' tiene consumidor, pero no hay cola");
        }
        for (String key : DomainEventRoutingInventory.UNCONSUMED) {
            assertEquals(Set.of(DomainEventsTopologyNames.UNCONSUMED_QUEUE), boundTo(topology, key),
                    "'" + key + "' ya tiene consumidor: moverla de UNCONSUMED a CONSUMED en DomainEventRoutingInventory");
        }
    }

    @Test
    void everyConsumerQueueDeadLettersIntoABoundDlxKey() throws IllegalAccessException {
        Topology topology = load();

        List<String> violations = TopologyVerifier.violations(topology.queues(), topology.bindings(), allConstants());

        assertTrue(violations.isEmpty(), String.join("\n", violations));
    }
}
