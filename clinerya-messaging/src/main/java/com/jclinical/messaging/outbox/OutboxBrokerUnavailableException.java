package com.jclinical.messaging.outbox;

/**
 * Indisponibilidad global del broker (conexion o canal), no atribuible a un evento: el relay se detiene en
 * este ciclo y NO cuenta el fallo contra el evento, para que una caida del broker no aparte eventos sanos
 * como {@code dead}. El mensaje nunca contiene el payload.
 */
public class OutboxBrokerUnavailableException extends RuntimeException {

    public OutboxBrokerUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
