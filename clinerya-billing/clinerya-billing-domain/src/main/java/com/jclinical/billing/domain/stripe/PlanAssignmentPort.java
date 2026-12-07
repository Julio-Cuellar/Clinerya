package com.jclinical.billing.domain.stripe;

import com.jclinical.billing.domain.model.AssignPlanCommand;
import com.jclinical.core.plan.PlanSnapshot;
import java.util.Optional;
import java.util.UUID;

public interface PlanAssignmentPort {

    Optional<PlanSnapshot> currentPlan(UUID clinicId);

    PlanSnapshot assign(AssignPlanCommand command);
}
