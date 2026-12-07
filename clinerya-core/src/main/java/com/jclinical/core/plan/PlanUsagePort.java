package com.jclinical.core.plan;

import java.util.UUID;

/** Consumo actual de una clínica frente a los topes de su plan. */
public interface PlanUsagePort {

    PlanUsage usageOf(UUID clinicId);

    /**
     * @param collaborators colaboradores activos, sin contar al propietario
     * @param activeRooms consultorios activos
     * @param storageBytes bytes almacenados
     */
    record PlanUsage(long collaborators, long activeRooms, long storageBytes) {
    }
}
