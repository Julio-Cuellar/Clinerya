package com.jclinical.core.plan;

import java.util.Optional;

/**
 * Reglas de tope del plan. Solo bloquean altas nuevas: nunca desactivan ni borran
 * lo que ya existe. Una clínica sin plan no puede agregar nada (falla cerrada).
 */
public final class PlanLimitGuard {

    private PlanLimitGuard() {
    }

    /**
     * Con el plan vencido (LAPSED) la clínica es de solo lectura. Sin plan no decide: ahí los
     * permisos efectivos ya cierran todo (falla cerrada).
     */
    public static void requireWritable(Optional<PlanSnapshot> plan) {
        if (plan.isPresent() && !plan.get().allowsWrites()) {
            throw new PlanReadOnlyException();
        }
    }

    /**
     * @param currentUsers colaboradores activos hoy, sin contar al propietario
     */
    public static void requireUserSeat(Optional<PlanSnapshot> plan, long currentUsers) {
        long limit = plan.map(PlanSnapshot::userLimit).orElse(0);
        if (currentUsers >= limit) {
            throw new PlanLimitExceededException(PlanLimitType.USERS, limit, currentUsers);
        }
    }

    /**
     * @param activeRooms consultorios activos hoy
     */
    public static void requireRoom(Optional<PlanSnapshot> plan, long activeRooms) {
        if (plan.isPresent() && plan.get().roomLimit() == null) {
            return;
        }
        long limit = plan.map(PlanSnapshot::roomLimit).orElse(0);
        if (activeRooms >= limit) {
            throw new PlanLimitExceededException(PlanLimitType.ROOMS, limit, activeRooms);
        }
    }

    /**
     * Exige que el archivo nuevo quepa en el almacenamiento del plan. No hace nada si el plan no limita el
     * almacenamiento (Max).
     *
     * @param usedBytes     bytes ya usados por la clínica
     * @param incomingBytes bytes que se quieren agregar
     * @throws PlanLimitExceededException si el total superaría el tope (sin plan, el tope es cero)
     */
    public static void requireStorage(Optional<PlanSnapshot> plan, long usedBytes, long incomingBytes) {
        if (!hasStorageCap(plan)) {
            return;
        }
        long limit = plan.map(PlanSnapshot::storageLimitBytes).orElse(0L);
        if (usedBytes + incomingBytes > limit) {
            throw new PlanLimitExceededException(PlanLimitType.STORAGE, limit, usedBytes);
        }
    }

    /** Falso solo cuando el plan no limita el almacenamiento (Max). */
    public static boolean hasStorageCap(Optional<PlanSnapshot> plan) {
        return plan.isEmpty() || plan.get().storageLimitBytes() != null;
    }
}
