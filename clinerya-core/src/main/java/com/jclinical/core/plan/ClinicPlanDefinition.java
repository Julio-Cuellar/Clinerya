package com.jclinical.core.plan;

import com.jclinical.core.security.StaffPermission;
import java.util.Set;

/**
 * Lo que ofrece un plan comercial.
 *
 * @param code        plan al que pertenece
 * @param displayName nombre que ve el cliente
 * @param limits      topes de usuarios, consultorios y almacenamiento incluidos
 * @param permissions permisos del personal que el plan habilita (copia inmutable)
 */
public record ClinicPlanDefinition(
        ClinicPlanCode code,
        String displayName,
        PlanLimits limits,
        Set<StaffPermission> permissions) {

    public ClinicPlanDefinition {
        permissions = Set.copyOf(permissions);
    }

    /** Si el plan habilita el permiso, sin considerar el estado de la suscripción. */
    public boolean includes(StaffPermission permission) {
        return permissions.contains(permission);
    }
}
