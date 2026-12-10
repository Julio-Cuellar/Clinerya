package com.jclinical.messaging.outbox;

import java.util.UUID;

@FunctionalInterface
public interface OutboxEventSender {

    /**
     * @param eventId id de la fila del outbox; sirve para seguir el evento en los logs sin
     *                imprimir su contenido.
     */
    void send(UUID eventId, String routingKey, Object payload);
}
