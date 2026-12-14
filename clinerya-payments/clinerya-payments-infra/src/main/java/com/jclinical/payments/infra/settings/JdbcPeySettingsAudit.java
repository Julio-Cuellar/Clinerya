package com.jclinical.payments.infra.settings;

import com.jclinical.payments.domain.settings.PeySettingsAuditPort;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

/** Persiste una fila de metadatos por acción de configuración, en la transacción de la operación. */
public class JdbcPeySettingsAudit implements PeySettingsAuditPort {

    private static final String INSERT = """
            INSERT INTO payments.pey_settings_audit (id, clinic_id, user_id, action, at)
            VALUES (?, ?, ?, ?, ?)
            """;

    private final JdbcTemplate jdbc;

    /** Usa el JdbcTemplate transaccional del módulo. */
    public JdbcPeySettingsAudit(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void record(UUID clinicId, UUID userId, Action action, Instant at) {
        jdbc.update(INSERT, UUID.randomUUID(), clinicId, userId, action.name(), at.atOffset(ZoneOffset.UTC));
    }
}
