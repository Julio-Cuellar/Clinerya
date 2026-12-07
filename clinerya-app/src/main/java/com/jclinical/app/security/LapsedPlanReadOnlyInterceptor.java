package com.jclinical.app.security;

import com.jclinical.core.plan.ClinicPlanEntitlementPort;
import com.jclinical.core.plan.PlanLimitGuard;
import com.jclinical.patients.domain.model.Patient;
import com.jclinical.patients.domain.ports.in.GetPatientUseCase;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

/**
 * Red de seguridad del modo solo lectura: con el plan vencido (LAPSED) ninguna ruta de clínica ni de
 * paciente acepta escrituras, aunque el servicio no revise el permiso. Los permisos efectivos ya
 * apagan lo que escribe; esto cubre además rutas que solo comprueban pertenencia (como las de
 * pacientes) y cualquier endpoint que se agregue sin esa revisión. Las rutas de facturación quedan
 * fuera (ver {@link ClinicAccessWebConfig}) para que el titular pueda reactivar.
 *
 * <p>Lanza {@code PlanReadOnlyException}, que el manejador global traduce a 409 PLAN_LAPSED_READ_ONLY.
 */
@Component
@RequiredArgsConstructor
public class LapsedPlanReadOnlyInterceptor implements HandlerInterceptor {

    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");
    private static final String PATIENT_ROUTES = "/api/v1/patients/";

    private final ClinicPlanEntitlementPort plans;
    private final GetPatientUseCase patients;

    @Override
    @SuppressWarnings("unchecked")
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (SAFE_METHODS.contains(request.getMethod())) {
            return true;
        }
        Object attribute = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        if (!(attribute instanceof Map<?, ?> rawVars)) {
            return true;
        }
        Optional<UUID> clinicId = resolveClinic((Map<String, String>) rawVars, request.getRequestURI());
        clinicId.ifPresent(id -> PlanLimitGuard.requireWritable(plans.findPlanOrEmpty(id)));
        return true;
    }

    private Optional<UUID> resolveClinic(Map<String, String> pathVariables, String requestUri) {
        String clinicId = pathVariables.get("clinicId");
        if (clinicId != null) {
            return Optional.of(UUID.fromString(clinicId));
        }
        if (requestUri == null || !requestUri.startsWith(PATIENT_ROUTES)) {
            return Optional.empty();
        }
        String patientId = pathVariables.getOrDefault("patientId", pathVariables.get("id"));
        if (patientId == null) {
            return Optional.empty();
        }
        // Un paciente inexistente lo responde el controlador (404); aqui no se decide nada.
        return patients.getPatientById(UUID.fromString(patientId)).map(Patient::getClinicId);
    }
}
