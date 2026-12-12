package com.jclinical.messaging.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.ImmediateRequeueAmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.connection.CorrelationData.Confirm;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.retry.RepublishMessageRecoverer;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * {@link RepublishMessageRecoverer} que espera el <i>publisher confirm</i> de la republicacion en
 * {@code jclinical.dlx} y verifica que el mensaje no fue devuelto por falta de ruta. El recoverer original
 * publicaba sin confirm: si el broker rechazaba el mensaje o el DLX no tenia binding, el listener lo daba
 * por procesado y el mensaje se perdia. Si la republicacion no se confirma, lanza
 * {@link ImmediateRequeueAmqpException}: el mensaje vuelve a su cola de origen (se reintenta tras el backoff)
 * en vez de rechazarse, porque un rechazo dependeria del mismo DLX que acaba de fallar. El log solo lleva
 * cola, clave y motivo, nunca el cuerpo del mensaje.
 */
@Slf4j
public class ConfirmedDeadLetterRecoverer extends RepublishMessageRecoverer {

    private final RabbitTemplate rabbitTemplate;
    private final Duration confirmTimeout;

    public ConfirmedDeadLetterRecoverer(RabbitTemplate rabbitTemplate, String deadLetterExchange,
                                        Duration confirmTimeout) {
        super(rabbitTemplate, deadLetterExchange);
        this.rabbitTemplate = rabbitTemplate;
        this.confirmTimeout = confirmTimeout;
        // Por defecto se antepone "error." a la clave; en el DLX (direct) eso no coincide con ningun binding.
        setErrorRoutingKeyPrefix("");
    }

    @Override
    protected void doSend(String exchange, String routingKey, Message message) {
        CorrelationData correlation = new CorrelationData(UUID.randomUUID().toString());
        String failure;
        try {
            rabbitTemplate.send(exchange, routingKey, message, correlation);
            failure = awaitFailure(correlation);
        } catch (AmqpException exception) {
            failure = "error de envio " + exception.getClass().getSimpleName();
        }
        if (failure != null) {
            String where = "republicacion en " + exchange + " con clave '" + routingKey + "' (cola origen: "
                    + message.getMessageProperties().getConsumerQueue() + ")";
            log.error("No se confirmo la {}: {}; el mensaje vuelve a su cola.", where, failure);
            throw new ImmediateRequeueAmqpException("No se confirmo la " + where + ": " + failure);
        }
    }

    /** @return {@code null} si el broker confirmo sin devolver el mensaje; el motivo del fallo en otro caso. */
    private String awaitFailure(CorrelationData correlation) {
        Confirm confirm;
        try {
            confirm = correlation.getFuture().get(confirmTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException exception) {
            return "sin confirm en " + confirmTimeout.toMillis() + " ms";
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return "espera interrumpida";
        } catch (ExecutionException exception) {
            return "error esperando el confirm";
        }
        if (correlation.getReturned() != null) {
            return "devuelto sin ruta (" + correlation.getReturned().getReplyText() + ")";
        }
        return confirm.isAck() ? null : "nack del broker";
    }
}
