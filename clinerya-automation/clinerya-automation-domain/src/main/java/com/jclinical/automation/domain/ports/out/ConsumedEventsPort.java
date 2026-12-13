package com.jclinical.automation.domain.ports.out;

import java.util.UUID;

/**
 * Inbox de los consumidores de eventos de pago (I6, regla §2.7): {@code automation.consumed_events}. Se escribe en la
 * misma transaccion que los efectos del evento; si la transaccion revierte, el evento no queda consumido y su
 * redelivery se aplica.
 */
public interface ConsumedEventsPort {

    /**
     * Registra el evento como consumido ({@code INSERT ... ON CONFLICT DO NOTHING}).
     *
     * @return {@code true} si es la primera vez (hay que aplicarlo); {@code false} si ya estaba (replay: no-op)
     */
    boolean markConsumed(UUID eventId);
}
