package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.webhook.IntentLinkPort;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Optional;
import java.util.UUID;

/**
 * Búsqueda (sin bloqueo) del intent de un webhook por {@code pey_charge_id}, que es único
 * ({@code ux_payment_intents_pey_charge}), y enlace del cobro de un intent que no lo tenía.
 */
public class JdbcIntentLinks implements IntentLinkPort {

    private final JdbcTemplate jdbc;

    public JdbcIntentLinks(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<UUID> findIdByChargeId(String chargeId) {
        if (chargeId == null) {
            return Optional.empty();
        }
        return jdbc.queryForList("SELECT id FROM payments.payment_intents WHERE pey_charge_id = ?", UUID.class,
                chargeId).stream().findFirst();
    }

    @Override
    public boolean exists(UUID intentId) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM payments.payment_intents WHERE id = ?",
                Integer.class, intentId);
        return count != null && count > 0;
    }

    @Override
    public boolean bindChargeId(UUID intentId, String chargeId) {
        return jdbc.update("""
                UPDATE payments.payment_intents SET pey_charge_id = ?, updated_at = now(), version = version + 1
                WHERE id = ? AND pey_charge_id IS NULL
                """, chargeId, intentId) == 1;
    }
}
