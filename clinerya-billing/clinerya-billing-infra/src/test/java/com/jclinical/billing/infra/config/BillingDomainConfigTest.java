package com.jclinical.billing.infra.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.jclinical.billing.domain.model.AssignPlanCommand;
import com.jclinical.billing.domain.model.ClinicEntitlement;
import com.jclinical.billing.domain.ports.out.ClinicEntitlementRepositoryPort;
import com.jclinical.billing.domain.ports.out.EntitlementAuditPort;
import com.jclinical.billing.domain.service.ClinicPlanService;
import com.jclinical.core.plan.ClinicPlanCode;
import com.jclinical.core.plan.PlanStatus;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BillingDomainConfigTest {

    private final ClinicEntitlementRepositoryPort repository = mock(ClinicEntitlementRepositoryPort.class);
    private final EntitlementAuditPort audit = mock(EntitlementAuditPort.class);
    private final BillingDomainConfig config = new BillingDomainConfig();

    @Test
    void createsThePlanServiceWithTheConfiguredCacheTtl() {
        ClinicPlanService service = config.clinicPlanService(repository, audit, (key, event) -> { }, 30);
        UUID clinicId = UUID.randomUUID();
        when(repository.findByClinicId(clinicId))
                .thenReturn(Optional.of(new ClinicEntitlement(clinicId, ClinicPlanCode.PLUS, PlanStatus.ACTIVE, 0, 0L)));

        assertNotNull(service);
        assertEquals(ClinicPlanCode.PLUS, service.findPlan(clinicId).orElseThrow().planCode());
    }

    @Test
    void transactionalAssignerDelegatesToTheDomainService() {
        ClinicPlanService service = mock(ClinicPlanService.class);
        var assigner = new TransactionalPlanAssigner(service);
        var command = new AssignPlanCommand(UUID.randomUUID(), ClinicPlanCode.MAX, PlanStatus.ACTIVE, 0, 0L, null, "demo");

        assigner.assign(command);

        verify(service).assignPlan(command);
        assertTrue(true);
    }
}
