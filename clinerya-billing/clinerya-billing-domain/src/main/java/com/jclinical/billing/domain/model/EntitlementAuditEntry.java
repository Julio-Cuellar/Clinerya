package com.jclinical.billing.domain.model;

import com.jclinical.core.plan.ClinicPlanCode;
import com.jclinical.core.plan.PlanStatus;
import java.time.Instant;
import java.util.UUID;

/** Registro de un cambio de plan. {@code fromPlan} es nulo en la primera asignación. */
public record EntitlementAuditEntry(
        UUID clinicId,
        ClinicPlanCode fromPlan,
        PlanStatus fromStatus,
        ClinicPlanCode toPlan,
        PlanStatus toStatus,
        int extraUsers,
        long extraStorageBytes,
        UUID actorUserId,
        String reason,
        Instant occurredAt) {
}
