package com.jclinical.messaging.adapters;

import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.messaging.outbox.OutboxEventSender;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * Ultimo tramo del outbox: entrega el evento ya reconstruido al exchange de dominio. Se envia el
 * record original con convertAndSend para que los consumidores reciban exactamente el mismo mensaje
 * (JSON y cabecera de tipo) que cuando los servicios publicaban directo.
 *
 * <p>Los eventos de antifraude ({@code fraud.*}) y de pagos ({@code payment.*}) llevan montos, el
 * hash del paciente y referencias de cobro: de ellos solo se registra la clave y el id del evento
 * (CLINYA-59, hallazgo C16).
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class RabbitOutboxEventSender implements OutboxEventSender {

    /** Prefijos de clave de ruteo cuyo contenido nunca se escribe en el log. */
    static final List<String> PAYLOAD_NOT_LOGGED_PREFIXES = List.of("fraud.", "payment.");

    private final RabbitTemplate rabbitTemplate;

    @Override
    public void send(UUID eventId, String routingKey, Object payload) {
        if (payloadMustNotBeLogged(routingKey)) {
            log.info(">>>> [RABBITMQ] Publicando evento '{}' (eventId={})", routingKey, eventId);
        } else {
            log.info(">>>> [RABBITMQ] Publicando evento '{}' (eventId={}) -> {}", routingKey, eventId, payload);
        }
        rabbitTemplate.convertAndSend(DomainEventRoutingKeys.DOMAIN_EVENTS_EXCHANGE, routingKey, payload);
    }

    static boolean payloadMustNotBeLogged(String routingKey) {
        return routingKey != null && PAYLOAD_NOT_LOGGED_PREFIXES.stream().anyMatch(routingKey::startsWith);
    }
}
