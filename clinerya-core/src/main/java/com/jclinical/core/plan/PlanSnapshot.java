package com.jclinical.core.plan;

import com.jclinical.core.security.StaffPermission;

/**
 * Estado del plan de una clínica en un momento dado.
 *
 * @param extraUsers usuarios adicionales contratados
 * @param extraStorageBytes almacenamiento adicional contratado, en bytes
 */
public record PlanSnapshot(ClinicPlanCode planCode, PlanStatus status, int extraUsers, long extraStorageBytes) {

    public PlanSnapshot {
        if (planCode == null || status == null) {
            throw new IllegalArgumentException("Plan y estado son obligatorios.");
        }
        if (extraUsers < 0 || extraStorageBytes < 0) {
            throw new IllegalArgumentException("Los extras no pueden ser negativos.");
        }
    }

    /** Definición del catálogo que corresponde a este plan. */
    public ClinicPlanDefinition definition() {
        return ClinicPlanCatalog.get(planCode);
    }

    /** Si el plan incluye el permiso, sin considerar el estado; para el permiso efectivo use {@link #enables}. */
    public boolean includes(StaffPermission permission) {
        return definition().includes(permission);
    }

    /** Colaboradores permitidos además del propietario. */
    public int userLimit() {
        return definition().limits().includedUsers() + extraUsers;
    }

    /** Consultorios máximos, o {@code null} si no hay tope. */
    public Integer roomLimit() {
        return definition().limits().maxRooms();
    }

    /** Almacenamiento máximo en bytes, o {@code null} si no hay tope. */
    public Long storageLimitBytes() {
        Long included = definition().limits().includedStorageBytes();
        return included == null ? null : included + extraStorageBytes;
    }

    /** Falso solo con el plan vencido (LAPSED), que deja la clínica en solo lectura. */
    public boolean allowsWrites() {
        return status != PlanStatus.LAPSED;
    }

    /**
     * Permiso efectivo del plan: lo incluye y el estado lo permite. Con el plan vencido (LAPSED) la
     * clínica queda en solo lectura: sobreviven las consultas (VIEW_*, incluido el expediente
     * clínico, que nunca se bloquea) y la exportación de pacientes; todo lo que escribe se apaga.
     */
    public boolean enables(StaffPermission permission) {
        return includes(permission) && (allowsWrites() || survivesLapse(permission));
    }

    private static boolean survivesLapse(StaffPermission permission) {
        return permission.name().startsWith("VIEW_") || permission == StaffPermission.EXPORT_PATIENTS;
    }
}
