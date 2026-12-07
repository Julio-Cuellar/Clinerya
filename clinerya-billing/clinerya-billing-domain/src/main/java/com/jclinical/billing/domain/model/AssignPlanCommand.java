package com.jclinical.billing.domain.model;

import com.jclinical.core.plan.ClinicPlanCode;
import com.jclinical.core.plan.PlanStatus;
import java.util.UUID;

/**
 * Orden de asignar o cambiar el plan de una clínica.
 *
 * @param actorUserId quién la ordena; {@code null} si la origina el sistema
 */
public record AssignPlanCommand(
        UUID clinicId,
        ClinicPlanCode planCode,
        PlanStatus status,
        int extraUsers,
        long extraStorageBytes,
        UUID actorUserId,
        String reason) {
}
