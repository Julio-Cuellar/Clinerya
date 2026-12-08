package com.jclinical.billing.infra.adapters.in.web.dto;

/**
 * Cuerpo de la asignación manual de plan (solo administradores de plataforma).
 *
 * @param planCode          PLUS, PRO o MAX
 * @param status            estado del plan: ACTIVE, GRACE o LAPSED
 * @param extraUsers        usuarios extra sobre los incluidos; no negativo
 * @param extraStorageBytes almacenamiento extra en bytes; no negativo
 * @param reason            motivo que queda en la bitácora
 */
public record AssignPlanRequest(
        String planCode,
        String status,
        int extraUsers,
        long extraStorageBytes,
        String reason) {
}
