package com.jclinical.billing.infra.adapters.out.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.billing.domain.ports.out.BillingOutboxPort;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Inserta el evento con el mismo {@link JdbcTemplate} del cambio de estado, así que entra en su
 * transacción. Si no se puede serializar lanza una excepción para revertir todo y no perder el evento.
 */
public class JdbcBillingOutbox implements BillingOutboxPort {

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public JdbcBillingOutbox(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public void enqueue(String routingKey, Object event) {
        String payload;
        try {
            payload = json.writeValueAsString(event);
        } catch (JsonProcessingException | RuntimeException ex) {
            throw new IllegalStateException("No se pudo serializar el evento " + routingKey + " para la bandeja de salida.", ex);
        }
        jdbc.update("INSERT INTO billing.event_outbox (id, routing_key, payload, created_at) "
                + "VALUES (?, ?, ?::jsonb, clock_timestamp())",
                UUID.randomUUID(), routingKey, payload);
    }
}
