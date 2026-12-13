package com.jclinical.payments.domain.settings;

import java.time.Instant;
import java.util.UUID;

/** Bitácora de configuración de Pey. Recibe únicamente metadatos. */
@FunctionalInterface
public interface PeySettingsAuditPort {

    /** Agrega un registro fechado en UTC. Cada invocación agrega un registro independiente. */
    void record(UUID clinicId, UUID userId, Action action, Instant at);

    /** Acciones registrables de configuración. */
    enum Action {
        CREDENTIALS_UPDATED,
        ACCOUNT_UPDATED,
        SECRET_REMOVED_API_KEY,
        SECRET_REMOVED_WEBHOOK_SECRET,
        WEBHOOK_KEY_ROTATED,
        CONNECTION_TESTED
    }
}
