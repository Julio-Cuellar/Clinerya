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

    public ClinicPlanDefinition definition() {
        return ClinicPlanCatalog.get(planCode);
    }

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

    public boolean allowsWrites() {
        return status != PlanStatus.LAPSED;
    }
}
