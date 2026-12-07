package com.jclinical.core.plan;

import com.jclinical.core.security.StaffPermission;
import java.util.Set;

public record ClinicPlanDefinition(
        ClinicPlanCode code,
        String displayName,
        PlanLimits limits,
        Set<StaffPermission> permissions) {

    public ClinicPlanDefinition {
        permissions = Set.copyOf(permissions);
    }

    public boolean includes(StaffPermission permission) {
        return permissions.contains(permission);
    }
}
