package com.jclinical.billing.infra.adapters.in.web.dto;

/** Plan vigente de una clínica. Con {@code hasPlan=false} el resto de campos viene nulo. */
public record ClinicPlanResponse(
        boolean hasPlan,
        String planCode,
        String planName,
        String status,
        Integer extraUsers,
        Long extraStorageBytes,
        Integer userLimit,
        Integer roomLimit,
        Long storageLimitBytes) {
}
