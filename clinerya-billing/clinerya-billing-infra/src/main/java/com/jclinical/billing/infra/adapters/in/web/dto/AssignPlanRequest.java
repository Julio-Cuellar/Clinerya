package com.jclinical.billing.infra.adapters.in.web.dto;

public record AssignPlanRequest(
        String planCode,
        String status,
        int extraUsers,
        long extraStorageBytes,
        String reason) {
}
