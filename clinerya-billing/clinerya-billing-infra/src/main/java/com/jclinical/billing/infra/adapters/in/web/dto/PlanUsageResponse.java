package com.jclinical.billing.infra.adapters.in.web.dto;

/** Consumo de la clínica frente a sus topes. Un tope nulo significa sin límite. */
public record PlanUsageResponse(
        boolean hasPlan,
        long collaborators,
        Integer userLimit,
        long activeRooms,
        Integer roomLimit,
        long storageBytes,
        Long storageLimitBytes) {
}
