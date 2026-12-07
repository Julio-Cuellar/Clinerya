package com.jclinical.core.plan;

import java.util.Optional;
import java.util.UUID;

/** Puerto de consulta del plan vigente de una clínica. Vacío = clínica sin plan. */
public interface ClinicPlanEntitlementPort {

    Optional<PlanSnapshot> findPlan(UUID clinicId);
}
