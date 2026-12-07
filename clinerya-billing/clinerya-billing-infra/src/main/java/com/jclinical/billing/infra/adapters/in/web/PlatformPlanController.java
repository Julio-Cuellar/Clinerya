package com.jclinical.billing.infra.adapters.in.web;

import com.jclinical.billing.domain.model.AssignPlanCommand;
import com.jclinical.billing.infra.adapters.in.web.dto.AssignPlanRequest;
import com.jclinical.billing.infra.adapters.in.web.dto.ClinicPlanResponse;
import com.jclinical.billing.infra.config.TransactionalPlanAssigner;
import com.jclinical.core.plan.ClinicPlanCode;
import com.jclinical.core.plan.PlanSnapshot;
import com.jclinical.core.plan.PlanStatus;
import com.jclinical.core.security.PlatformAccessDeniedException;
import com.jclinical.users.domain.model.User;
import com.jclinical.users.infra.security.CurrentUserResolver;
import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Asignación manual de plan para el administrador de plataforma, sin Stripe. Apagada por defecto:
 * el endpoint no existe salvo con {@code app.billing.manual-assignment-enabled=true}.
 */
@RestController
@RequestMapping("/api/v1/platform/clinics/{clinicId}/plan")
@ConditionalOnProperty(name = "app.billing.manual-assignment-enabled", havingValue = "true")
@RequiredArgsConstructor
public class PlatformPlanController {

    private final TransactionalPlanAssigner assigner;
    private final CurrentUserResolver currentUserResolver;

    /**
     * Sondeo para la interfaz: 204 si la asignacion manual esta disponible para quien consulta.
     * Con el flag apagado el controlador no existe (404); sin ser administrador responde 403.
     */
    @GetMapping("/assignment")
    public ResponseEntity<Void> availability(@PathVariable UUID clinicId) {
        requirePlatformAdmin();
        return ResponseEntity.noContent().build();
    }

    /**
     * Asigna a mano el plan de una clínica sin pasar por Stripe. Solo administradores de plataforma y con la
     * asignación manual habilitada; la bitácora guarda quién lo hizo y el motivo.
     */
    @PutMapping
    public ResponseEntity<ClinicPlanResponse> assign(
            @PathVariable UUID clinicId,
            @RequestBody AssignPlanRequest request) {
        User actor = requirePlatformAdmin();
        ClinicPlanCode code = ClinicPlanCode.fromText(request.planCode());
        PlanStatus status = parseStatus(request.status());
        PlanSnapshot snapshot = assigner.assign(new AssignPlanCommand(
                clinicId, code, status, request.extraUsers(), request.extraStorageBytes(),
                actor.getId(), request.reason()));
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

    private User requirePlatformAdmin() {
        User actor = currentUserResolver.getCurrentUser();
        if (!actor.isPlatformAdmin()) {
            throw new PlatformAccessDeniedException(
                    "Se requieren permisos de administrador de plataforma para esta operacion.");
        }
        return actor;
    }

    private static PlanStatus parseStatus(String text) {
        if (text == null || text.isBlank()) {
            return PlanStatus.ACTIVE;
        }
        try {
            return PlanStatus.valueOf(text.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Estado de plan desconocido: " + text.trim(), ex);
        }
    }
}
