package com.jclinical.app.payments;

import com.jclinical.core.security.StaffPermission;
import com.jclinical.core.security.StaffPermissionCheckerPort;
import com.jclinical.payments.domain.settings.PeySettingsPermissionPort;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Autoriza la configuración de Pey (API key, cuenta receptora y anticipos) con MANAGE_INTEGRATIONS.
 * MANAGE_CODI_PAYMENTS solo permite operar cobros: recepción lo tiene por defecto y no debe poder
 * cambiar la cuenta que recibe el dinero.
 */
@Component
public class PeySettingsPermissionAdapter implements PeySettingsPermissionPort {

    private final StaffPermissionCheckerPort staff;

    /** Recibe el verificador compartido de permisos del personal de la clínica. */
    public PeySettingsPermissionAdapter(StaffPermissionCheckerPort staff) {
        this.staff = staff;
    }

    @Override
    public boolean canManageIntegrations(UUID userId, UUID clinicId) {
        return staff.hasPermission(clinicId, userId, StaffPermission.MANAGE_INTEGRATIONS);
    }
}
