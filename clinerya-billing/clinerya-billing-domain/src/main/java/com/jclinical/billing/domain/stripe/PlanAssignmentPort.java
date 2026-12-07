package com.jclinical.billing.domain.stripe;

import com.jclinical.billing.domain.model.AssignPlanCommand;
import com.jclinical.core.plan.PlanSnapshot;
import java.util.Optional;
import java.util.UUID;

/** Puerto por el que la facturación de Stripe lee y cambia el plan de una clínica, sin conocer su persistencia. */
public interface PlanAssignmentPort {

    Optional<PlanSnapshot> currentPlan(UUID clinicId);

    PlanSnapshot assign(AssignPlanCommand command);
}
