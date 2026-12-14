package com.jclinical.messaging.outbox;

import java.util.List;
import java.util.UUID;
import java.time.LocalDateTime;

public interface OutboxStore {

    void append(OutboxEvent event);

    /** Pendientes en orden de publicacion, sin los que ya se entregaron ni los apartados como muertos. */
    List<OutboxEvent> claimBatch(int limit);

    void markPublished(UUID eventId);

    /** El broker rechazo o no respondio: el evento se reintenta en el siguiente ciclo. */
    void markFailed(UUID eventId, String error);

    /** Registra el fallo y el instante UTC (LocalDateTime sin zona) a partir del cual puede reintentarse. */
    default void markFailed(UUID eventId, String error, LocalDateTime retryAt) {
        markFailed(eventId, error);
    }

    /** El evento no se puede reconstruir: se aparta para revision y deja de bloquear la cola. */
    void markDead(UUID eventId, String error);

    /** Restaura idempotentemente un evento dead por ID, reinicia intentos y aplica el instante UTC recibido. */
    default boolean replayDead(UUID eventId, LocalDateTime retryAt) {
        throw new UnsupportedOperationException("Replay de outbox no implementado");
    }

    /** Restaura hasta {@code limit} eventos dead y reinicia intentos, aplicando el instante UTC recibido. */
    default int replayDeadBatch(int limit, LocalDateTime retryAt) {
        throw new UnsupportedOperationException("Replay de outbox no implementado");
    }
}
