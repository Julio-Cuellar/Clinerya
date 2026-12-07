package com.jclinical.billing.domain.model;

import com.jclinical.core.plan.ClinicPlanCode;
import com.jclinical.core.plan.PlanSnapshot;
import com.jclinical.core.plan.PlanStatus;
import java.util.UUID;

/** Plan asignado a una clínica, con extras contratados. */
public record ClinicEntitlement(
        UUID clinicId,
        ClinicPlanCode planCode,
        PlanStatus status,
        int extraUsers,
        long extraStorageBytes) {

    /** Vista de solo lectura del plan (sin la clínica) que usan los controles de límites y permisos. */
    public PlanSnapshot toSnapshot() {
        return new PlanSnapshot(planCode, status, extraUsers, extraStorageBytes);
    }
}
