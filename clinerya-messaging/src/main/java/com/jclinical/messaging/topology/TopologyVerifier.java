package com.jclinical.messaging.topology;

import com.jclinical.core.events.DomainEventRoutingKeys;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Binding.DestinationType;
import org.springframework.amqp.core.Queue;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Verifica (sin broker) la topologia declarada para un conjunto de routing keys (IT-12a, E14): cada clave
 * tiene al menos una cola enlazada al exchange de dominio; cada cola de consumidor declara
 * {@code x-dead-letter-exchange = jclinical.dlx} y {@code x-dead-letter-routing-key = <clave>}; y la clave
 * tiene un binding en {@code jclinical.dlx} hacia alguna cola. El buzon {@code domain.unconsumed} esta
 * exento de DLX (es un sumidero temporal con TTL). Util tambien para las pruebas de B6/B9/A4/K5.
 */
public final class TopologyVerifier {

    private TopologyVerifier() {
    }

    /**
     * @return descripciones de cada incumplimiento (lista vacia si la topologia es correcta).
     */
    public static List<String> violations(Collection<Queue> queues, Collection<Binding> bindings,
                                          Collection<String> routingKeys) {
        List<String> violations = new ArrayList<>();
        for (String key : routingKeys) {
            List<Binding> consumers = bindings.stream()
                    .filter(b -> DomainEventRoutingKeys.DOMAIN_EVENTS_EXCHANGE.equals(b.getExchange()))
                    .filter(b -> b.getDestinationType() == DestinationType.QUEUE)
                    .filter(b -> key.equals(b.getRoutingKey()))
                    .toList();
            if (consumers.isEmpty()) {
                violations.add("La routing key '" + key + "' no tiene ninguna cola enlazada a "
                        + DomainEventRoutingKeys.DOMAIN_EVENTS_EXCHANGE);
                continue;
            }
            boolean needsDeadLetterBinding = false;
            for (Binding consumer : consumers) {
                if (DomainEventsTopologyNames.UNCONSUMED_QUEUE.equals(consumer.getDestination())) {
                    continue;
                }
                needsDeadLetterBinding = true;
                Queue queue = queues.stream().filter(q -> q.getName().equals(consumer.getDestination()))
                        .findFirst().orElse(null);
                if (queue == null) {
                    violations.add("La cola '" + consumer.getDestination() + "' enlazada a '" + key + "' no esta declarada");
                    continue;
                }
                Map<String, Object> args = queue.getArguments();
                if (!DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE.equals(args.get("x-dead-letter-exchange"))) {
                    violations.add("La cola '" + queue.getName() + "' (clave '" + key
                            + "') no declara x-dead-letter-exchange=" + DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE);
                } else if (!Objects.equals(key, args.get("x-dead-letter-routing-key"))) {
                    violations.add("La cola '" + queue.getName() + "' (clave '" + key
                            + "') declara x-dead-letter-routing-key distinta de la clave: "
                            + args.get("x-dead-letter-routing-key"));
                }
            }
            if (needsDeadLetterBinding && bindings.stream().noneMatch(b ->
                    DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE.equals(b.getExchange())
                            && b.getDestinationType() == DestinationType.QUEUE
                            && key.equals(b.getRoutingKey()))) {
                violations.add("La routing key '" + key + "' no tiene binding en "
                        + DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE + ": sus mensajes muertos se descartarian");
            }
        }
        return violations;
    }
}
