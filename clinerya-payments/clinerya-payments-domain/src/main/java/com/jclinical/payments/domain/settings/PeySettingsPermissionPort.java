package com.jclinical.payments.domain.settings;

import java.util.UUID;

/** Consulta el permiso de administrar integraciones dentro de una clínica. Solo lectura. */
@FunctionalInterface
public interface PeySettingsPermissionPort {

    /** Indica si el usuario puede administrar las integraciones de la clínica indicada. */
    boolean canManageIntegrations(UUID userId, UUID clinicId);
}
