package com.jclinical.core.plan;

import java.util.Optional;
import java.util.UUID;

/** Puerto de consulta del plan vigente de una clínica. Vacío = clínica sin plan. */
public interface ClinicPlanEntitlementPort {

    Optional<PlanSnapshot> findPlan(UUID clinicId);

    /** Igual que {@link #findPlan}, pero un fallo del puerto cuenta como "sin plan" (falla cerrada). */
    default Optional<PlanSnapshot> findPlanOrEmpty(UUID clinicId) {
        try {
            return findPlan(clinicId);
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
    }
}
