package com.jclinical.core.plan;

import com.jclinical.core.security.StaffPermission;

/** Se lanza al conceder una función que el plan de la clínica no incluye. */
public class PlanFeatureNotIncludedException extends RuntimeException {

    private final StaffPermission permission;
    private final ClinicPlanCode requiredPlan;

    public PlanFeatureNotIncludedException(StaffPermission permission, ClinicPlanCode requiredPlan) {
        super("Esta función no está incluida en el plan de tu clínica. Disponible desde el plan "
                + ClinicPlanCatalog.get(requiredPlan).displayName() + ".");
        this.permission = permission;
        this.requiredPlan = requiredPlan;
    }

    public StaffPermission permission() {
        return permission;
    }

    public ClinicPlanCode requiredPlan() {
        return requiredPlan;
    }
}
