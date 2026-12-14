package com.jclinical.billing.infra.adapters.in.web;

import com.jclinical.billing.infra.adapters.in.web.dto.ClinicPlanResponse;
import com.jclinical.billing.infra.adapters.in.web.dto.PlanUsageResponse;
import com.jclinical.core.plan.ClinicPlanEntitlementPort;
import com.jclinical.core.plan.PlanSnapshot;
import com.jclinical.core.plan.PlanUsagePort;
import com.jclinical.users.infra.security.CurrentUserResolver;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Plan y consumo de una clínica. El acceso por membresía lo valida el interceptor de rutas de clínica. */
@RestController
@RequestMapping("/api/v1/clinics/{clinicId}/plan")
@RequiredArgsConstructor
public class ClinicPlanController {

    private final ClinicPlanEntitlementPort planPort;
    private final PlanUsagePort usagePort;
    private final CurrentUserResolver currentUserResolver;

    /** Plan vigente de la clínica; si nunca tuvo uno responde {@code hasPlan=false} con el resto vacío. */
    @GetMapping
    public ResponseEntity<ClinicPlanResponse> getPlan(@PathVariable UUID clinicId) {
        currentUserResolver.getCurrentUserId();
        Optional<PlanSnapshot> plan = planPort.findPlanOrEmpty(clinicId);
        if (plan.isEmpty()) {
            return ResponseEntity.ok(new ClinicPlanResponse(false, null, null, null, null, null, null, null, null));
        }
        PlanSnapshot snapshot = plan.get();
        return ResponseEntity.ok(new ClinicPlanResponse(
                true,
                snapshot.planCode().name(),
                snapshot.definition().displayName(),
                snapshot.status().name(),
                snapshot.extraUsers(),
                snapshot.extraStorageBytes(),
                snapshot.userLimit(),
                snapshot.roomLimit(),
                snapshot.storageLimitBytes()));
    }

    /** Consumo actual de la clínica (colaboradores, consultorios y almacenamiento) frente a los límites de su plan. */
    @GetMapping("/usage")
    public ResponseEntity<PlanUsageResponse> getUsage(@PathVariable UUID clinicId) {
        currentUserResolver.getCurrentUserId();
        Optional<PlanSnapshot> plan = planPort.findPlanOrEmpty(clinicId);
        PlanUsagePort.PlanUsage usage = usagePort.usageOf(clinicId);
        return ResponseEntity.ok(new PlanUsageResponse(
                plan.isPresent(),
                usage.collaborators(),
                plan.map(PlanSnapshot::userLimit).orElse(null),
                usage.activeRooms(),
                plan.map(PlanSnapshot::roomLimit).orElse(null),
                usage.storageBytes(),
                plan.map(PlanSnapshot::storageLimitBytes).orElse(null)));
    }
}
