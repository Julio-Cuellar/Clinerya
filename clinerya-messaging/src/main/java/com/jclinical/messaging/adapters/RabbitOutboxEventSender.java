package com.jclinical.messaging.adapters;

import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.messaging.outbox.OutboxBrokerUnavailableException;
import com.jclinical.messaging.outbox.OutboxDeliveryException;
import com.jclinical.messaging.outbox.OutboxDeliveryException.Kind;
import com.jclinical.messaging.outbox.OutboxEventSender;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpAuthenticationException;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.AmqpIOException;
import org.springframework.amqp.AmqpResourceNotAvailableException;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.connection.CorrelationData.Confirm;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Ultimo tramo del outbox: entrega el evento ya reconstruido al exchange de dominio y espera el
 * <i>publisher confirm</i> de ESE mensaje antes de volver (I5, E14). Se envia el record original con
 * convertAndSend para que los consumidores reciban exactamente el mismo mensaje (JSON y cabecera de
 * tipo) que cuando los servicios publicaban directo.
 *
 * <p>Requiere una plantilla con confirms correlacionados y {@code mandatory} (ver
 * {@link com.jclinical.messaging.config.RabbitTopologyConfig#rabbitTemplate}); sin confirms el envio
 * agotaria el timeout en cada evento.
 *
 * <p>El log INFO registra siempre solo la clave de ruteo y el id del evento, para cualquier evento:
 * los payloads pueden llevar montos, hashes del paciente, referencias de cobro o texto de pacientes
 * (CLINYA-59, hallazgo C16). Desde B15 el payload no se escribe a ningun nivel (tampoco en DEBUG), ni en
 * los mensajes de error.
 */
@Component
@Slf4j
public class RabbitOutboxEventSender implements OutboxEventSender {

    /** Espera maxima del confirm por evento (N-12). */
    static final Duration DEFAULT_CONFIRM_TIMEOUT = Duration.ofSeconds(3);

    private final RabbitTemplate rabbitTemplate;
    private final Duration confirmTimeout;

    @Autowired
    public RabbitOutboxEventSender(RabbitTemplate rabbitTemplate,
                                   @Value("${app.messaging.outbox.confirm-timeout-ms:3000}") long confirmTimeoutMs) {
        this(rabbitTemplate, Duration.ofMillis(confirmTimeoutMs));
    }

    public RabbitOutboxEventSender(RabbitTemplate rabbitTemplate) {
        this(rabbitTemplate, DEFAULT_CONFIRM_TIMEOUT);
    }

    public RabbitOutboxEventSender(RabbitTemplate rabbitTemplate, Duration confirmTimeout) {
        this.rabbitTemplate = rabbitTemplate;
        this.confirmTimeout = confirmTimeout;
    }

    /**
     * Publica y espera el confirm. Efectos: un mensaje persistente en {@code jclinical.domain.events}. Al
     * ser al-menos-una-vez, un timeout puede dejar el mensaje ya aceptado por el broker: el reintento lo
     * duplica y los consumidores deben ser idempotentes (I6).
     *
     * @throws OutboxDeliveryException          nack, mensaje devuelto sin ruta, timeout del confirm o error de
     *                                          envio atribuible a este evento (se cuenta para apartarlo como dead).
     * @throws OutboxBrokerUnavailableException conexion o canal caidos (global: no cuenta contra el evento).
     */
    @Override
    public void send(UUID eventId, String routingKey, Object payload) {
        log.info(">>>> [RABBITMQ] Publicando evento '{}' (eventId={})", routingKey, eventId);
        CorrelationData correlation = new CorrelationData(eventId.toString());
        try {
            rabbitTemplate.convertAndSend(DomainEventRoutingKeys.DOMAIN_EVENTS_EXCHANGE, routingKey, payload, correlation);
        } catch (AmqpConnectException | AmqpIOException | AmqpAuthenticationException
                 | AmqpResourceNotAvailableException exception) {
            // Solo el nombre de la clase: el mensaje de la excepcion no se propaga a logs ni a last_error.
            throw new OutboxBrokerUnavailableException(
                    "Broker no disponible al publicar el evento " + eventId + " (" + exception.getClass().getSimpleName() + ")",
                    null);
        } catch (AmqpException exception) {
            throw new OutboxDeliveryException(Kind.SEND_FAILED, eventId, routingKey, exception.getClass().getSimpleName());
        }

        Confirm confirm = awaitConfirm(eventId, routingKey, correlation);
        // El broker envia basic.return antes de basic.ack: si hay return, ya esta en el CorrelationData.
        if (correlation.getReturned() != null) {
            throw new OutboxDeliveryException(Kind.RETURNED, eventId, routingKey,
                    "replyCode=" + correlation.getReturned().getReplyCode()
                            + " replyText=" + correlation.getReturned().getReplyText());
        }
        if (!confirm.isAck()) {
            throw new OutboxDeliveryException(Kind.NACK, eventId, routingKey, confirm.getReason());
        }
    }

    private Confirm awaitConfirm(UUID eventId, String routingKey, CorrelationData correlation) {
        try {
            return correlation.getFuture().get(confirmTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException exception) {
            throw new OutboxDeliveryException(Kind.TIMEOUT, eventId, routingKey,
                    "sin confirm en " + confirmTimeout.toMillis() + " ms");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new OutboxBrokerUnavailableException(
                    "Espera del confirm interrumpida para el evento " + eventId, null);
        } catch (ExecutionException exception) {
            throw new OutboxDeliveryException(Kind.SEND_FAILED, eventId, routingKey,
                    exception.getCause() == null ? null : exception.getCause().getClass().getSimpleName());
        }
    }
}
