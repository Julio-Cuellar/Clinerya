package com.jclinical.billing.infra.adapters.in.web.dto;

import java.util.List;

/** Catálogo comercial: precios sin IVA en MXN por mes, topes y resumen de funciones. */
public record PlanCatalogResponse(
        List<PlanItem> plans,
        int extraUserMonthlyMxn,
        List<StoragePackage> storagePackages) {

    /**
     * Un plan del catálogo.
     *
     * @param includedUsers        colaboradores incluidos, o {@code null} si es ilimitado
     * @param maxRooms             consultorios máximos, o {@code null} si es ilimitado
     * @param includedStorageBytes almacenamiento incluido en bytes, o {@code null} si es ilimitado
     * @param permissionCount      cuántos permisos del personal habilita
     * @param modules              resumen de módulos incluidos
     */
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

    /** Paquete de almacenamiento extra: {@code gib} GiB por {@code monthlyMxn} MXN al mes, sin IVA. */
    public record StoragePackage(int gib, int monthlyMxn) {
    }
}
