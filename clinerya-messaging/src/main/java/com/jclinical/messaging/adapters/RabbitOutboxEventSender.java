package com.jclinical.messaging.adapters;

import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.messaging.outbox.OutboxEventSender;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Ultimo tramo del outbox: entrega el evento ya reconstruido al exchange de dominio. Se envia el
 * record original con convertAndSend para que los consumidores reciban exactamente el mismo mensaje
 * (JSON y cabecera de tipo) que cuando los servicios publicaban directo.
 *
 * <p>El log INFO registra siempre solo la clave de ruteo y el id del evento, para cualquier evento:
 * los payloads pueden llevar montos, hashes del paciente, referencias de cobro o texto de pacientes
 * (CLINYA-59, hallazgo C16). El payload completo solo se escribe en DEBUG.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class RabbitOutboxEventSender implements OutboxEventSender {

    private final RabbitTemplate rabbitTemplate;

    @Override
    public void send(UUID eventId, String routingKey, Object payload) {
        log.info(">>>> [RABBITMQ] Publicando evento '{}' (eventId={})", routingKey, eventId);
        log.debug(">>>> [RABBITMQ] Payload del evento '{}' (eventId={}) -> {}", routingKey, eventId, payload);
        rabbitTemplate.convertAndSend(DomainEventRoutingKeys.DOMAIN_EVENTS_EXCHANGE, routingKey, payload);
    }
}
