package com.jclinical.messaging.outbox;

import java.util.UUID;

/**
 * El broker no confirmo la entrega de UN evento concreto: nack, mensaje devuelto por no tener ruta, timeout
 * del confirm o error al enviarlo. El relay conserva la fila del outbox, cuenta el fallo contra ese evento y,
 * al agotar los reintentos, lo aparta como {@code dead}. El mensaje nunca contiene el payload.
 */
public class OutboxDeliveryException extends RuntimeException {

    /** Motivo del fallo correlacionado con el evento. */
    public enum Kind {
        /** El broker respondio nack al publicar. */
        NACK,
        /** El broker devolvio el mensaje (sin ruta con {@code mandatory}). */
        RETURNED,
        /** No llego el confirm dentro del timeout. */
        TIMEOUT,
        /** El envio fallo antes de salir (p. ej. serializacion). */
        SEND_FAILED
    }

    private final Kind kind;

    public OutboxDeliveryException(Kind kind, UUID eventId, String routingKey, String detail) {
        super("Evento " + eventId + " (" + routingKey + ") no entregado: " + kind
                + (detail == null || detail.isBlank() ? "" : " - " + detail));
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
