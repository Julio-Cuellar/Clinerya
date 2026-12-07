package com.jclinical.billing.infra.adapters.in.web.dto;

import java.util.List;

/** Catálogo comercial: precios sin IVA en MXN por mes, topes y resumen de funciones. */
public record PlanCatalogResponse(
        List<PlanItem> plans,
        int extraUserMonthlyMxn,
        List<StoragePackage> storagePackages) {

    public record PlanItem(
            String code,
            String name,
            int monthlyPriceMxn,
            Integer includedUsers,
            Integer maxRooms,
            Long includedStorageBytes,
            int permissionCount,
            List<String> modules) {
    }

    public record StoragePackage(int gib, int monthlyMxn) {
    }
}
