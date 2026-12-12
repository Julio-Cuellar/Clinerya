package com.jclinical.automation.infra.adapters.out.persistence;

import com.jclinical.automation.domain.ports.out.ConsumedEventsPort;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

/** Inbox de los consumidores de eventos de pago sobre {@code automation.consumed_events} (M5, I6). */
public class JdbcConsumedEvents implements ConsumedEventsPort {

    private static final String INSERT_SQL =
            "INSERT INTO automation.consumed_events (event_id) VALUES (?) ON CONFLICT (event_id) DO NOTHING";

    private final JdbcTemplate jdbcTemplate;

    public JdbcConsumedEvents(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** Debe llamarse dentro de la transaccion del evento: si revierte, el evento no queda consumido. */
    @Override
    public boolean markConsumed(UUID eventId) {
        return jdbcTemplate.update(INSERT_SQL, eventId) == 1;
    }
}
