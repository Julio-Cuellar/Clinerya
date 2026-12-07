package com.jclinical.billing.infra.adapters.out.persistence;

import com.jclinical.billing.domain.stripe.StripeEventInboxPort;
import java.sql.Timestamp;
import java.time.Instant;
import org.springframework.jdbc.core.JdbcTemplate;

/** Bandeja de entrada: el INSERT ... ON CONFLICT DO NOTHING decide si el evento es nuevo. */
public class JdbcStripeEventInbox implements StripeEventInboxPort {

    private final JdbcTemplate jdbc;

    public JdbcStripeEventInbox(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean registerIfNew(String eventId, String eventType, Instant stripeCreatedAt, String payload) {
        int inserted = jdbc.update(
                "INSERT INTO billing.stripe_webhook_events (event_id, event_type, stripe_created, payload) "
                        + "VALUES (?, ?, ?, ?::jsonb) ON CONFLICT (event_id) DO NOTHING",
                eventId, eventType, Timestamp.from(stripeCreatedAt), payload);
        return inserted == 1;
    }
}
