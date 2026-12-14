package com.jclinical.messaging.topology;

import com.jclinical.core.events.DomainEventRoutingKeys;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;

/**
 * Fabrica compartida de colas de consumidor de eventos de dominio. Garantiza que toda cola nueva declare
 * {@code x-dead-letter-exchange = jclinical.dlx} y {@code x-dead-letter-routing-key = <clave>}, de modo que
 * un rechazo sin reencolar llegue a la DLQ por el binding del DLX (y no se descarte). Usarla en B6/B9/A4/K5
 * evita redeclaraciones con argumentos distintos ({@code PRECONDITION_FAILED}).
 */
public final class EventQueues {

    private EventQueues() {
    }

    /** Cola durable de consumidor con DLX hacia {@code jclinical.dlx} usando la propia clave como DLK. */
    public static Queue consumerQueue(String name, String routingKey) {
        return QueueBuilder.durable(name)
                .withArgument("x-dead-letter-exchange", DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", routingKey)
                .build();
    }

    /** Binding explicito (sin comodines) de la cola al exchange de dominio. */
    public static Binding bindToDomainEvents(Queue queue, TopicExchange domainEventsExchange, String routingKey) {
        return BindingBuilder.bind(queue).to(domainEventsExchange).with(routingKey);
    }

    /** Binding de una DLQ en {@code jclinical.dlx} para la clave. */
    public static Binding bindToDeadLetterExchange(Queue deadLetterQueue, DirectExchange deadLetterExchange,
                                                   String routingKey) {
        return BindingBuilder.bind(deadLetterQueue).to(deadLetterExchange).with(routingKey);
    }
}
