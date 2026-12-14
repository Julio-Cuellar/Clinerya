package com.jclinical.messaging.outbox;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Evento de dominio en espera de entregarse al broker. {@code payloadType} es el nombre de la
 * clase del record original, para reconstruirlo tal cual antes de enviarlo. {@code attempts} son los
 * fallos de entrega ya registrados para este evento (0 si nunca fallo): el relay lo usa para apartarlo
 * como {@code dead} al llegar al maximo de reintentos.
 */
public record OutboxEvent(
        UUID id,
        String routingKey,
        String payloadType,
        String payload,
        LocalDateTime createdAt,
        int attempts
) {

    /** Evento recien creado: sin intentos fallidos. */
    public OutboxEvent(UUID id, String routingKey, String payloadType, String payload, LocalDateTime createdAt) {
        this(id, routingKey, payloadType, payload, createdAt, 0);
    }
}
