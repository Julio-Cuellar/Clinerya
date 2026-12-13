package com.jclinical.app.payments;

import com.jclinical.core.security.StaffPermission;
import com.jclinical.core.security.StaffPermissionCheckerPort;
import com.jclinical.payments.domain.settings.PeySettingsPermissionPort;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Aplica el mismo permiso de gestión de integraciones que usa Automation. */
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
