package com.jclinical.billing.infra.config;

import com.jclinical.billing.domain.model.AssignPlanCommand;
import com.jclinical.billing.domain.stripe.PlanAssignmentPort;
import com.jclinical.billing.domain.service.ClinicPlanService;
import com.jclinical.core.plan.PlanSnapshot;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Aplica un cambio de plan y su auditoría en una sola transacción. */
@Service
public class TransactionalPlanAssigner implements PlanAssignmentPort {

    private final ClinicPlanService service;

    public TransactionalPlanAssigner(ClinicPlanService service) {
        this.service = service;
    }

    @Override
    public java.util.Optional<PlanSnapshot> currentPlan(java.util.UUID clinicId) {
        return service.findPlan(clinicId);
    }

    @Override
    @Transactional
    public PlanSnapshot assign(AssignPlanCommand command) {
        return service.assignPlan(command);
    }
}
