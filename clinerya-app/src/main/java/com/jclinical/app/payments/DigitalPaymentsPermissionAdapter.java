package com.jclinical.app.payments;

import com.jclinical.core.security.StaffPermission;
import com.jclinical.core.security.StaffPermissionCheckerPort;
import com.jclinical.payments.domain.digital.DigitalPaymentsPermissionPort;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Traduce los permisos del personal de la clínica al puerto de pagos digitales. */
@Component
public class DigitalPaymentsPermissionAdapter implements DigitalPaymentsPermissionPort {
    private final StaffPermissionCheckerPort staff;

    public DigitalPaymentsPermissionAdapter(StaffPermissionCheckerPort staff) { this.staff = staff; }

    @Override
    public boolean canView(UUID userId, UUID clinicId) {
        return userId != null && clinicId != null && staff.hasPermission(clinicId, userId, StaffPermission.VIEW_ACCOUNTING);
    }

    @Override
    public boolean canManage(UUID userId, UUID clinicId) {
        return userId != null && clinicId != null && staff.hasPermission(clinicId, userId, StaffPermission.MANAGE_ACCOUNTING);
    }
}
