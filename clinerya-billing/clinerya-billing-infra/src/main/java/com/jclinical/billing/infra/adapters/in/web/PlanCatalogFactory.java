package com.jclinical.billing.infra.adapters.in.web;

import com.jclinical.billing.infra.adapters.in.web.dto.PlanCatalogResponse;
import com.jclinical.core.plan.ClinicPlanCatalog;
import com.jclinical.core.plan.ClinicPlanCode;
import com.jclinical.core.plan.ClinicPlanDefinition;
import com.jclinical.core.security.StaffPermission;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;

/** Arma el catálogo comercial a partir del catálogo en código y los precios vigentes. */
public final class PlanCatalogFactory {

    private static final Map<ClinicPlanCode, Integer> MONTHLY_PRICE_MXN = Map.of(
            ClinicPlanCode.PLUS, 399,
            ClinicPlanCode.PRO, 899,
            ClinicPlanCode.MAX, 2900);

    private static final int EXTRA_USER_MONTHLY_MXN = 50;

    /** Precio mensual en MXN sin IVA; el servidor es la única fuente de precios del cobro. */
    public static int monthlyPriceMxn(ClinicPlanCode code) {
        return MONTHLY_PRICE_MXN.get(code);
    }

    /** Precio mensual en MXN sin IVA de cada usuario extra por encima de los incluidos en el plan. */
    public static int extraUserMonthlyMxn() {
        return EXTRA_USER_MONTHLY_MXN;
    }

    /** Precio mensual en MXN sin IVA de un paquete de almacenamiento, o vacío si no existe en el catálogo. */
    public static OptionalInt storagePackageMonthlyMxn(int gib) {
        return STORAGE_PACKAGES.stream()
                .filter(pack -> pack.gib() == gib)
                .mapToInt(PlanCatalogResponse.StoragePackage::monthlyMxn)
                .findFirst();
    }

    private static final List<PlanCatalogResponse.StoragePackage> STORAGE_PACKAGES = List.of(
            new PlanCatalogResponse.StoragePackage(20, 25),
            new PlanCatalogResponse.StoragePackage(50, 55),
            new PlanCatalogResponse.StoragePackage(100, 99),
            new PlanCatalogResponse.StoragePackage(200, 179));

    /** Módulo comercial y el permiso que lo representa; aparece si el plan lo incluye. */
    private static final Map<String, StaffPermission> MODULES = modules();

    private PlanCatalogFactory() {
    }

    private static Map<String, StaffPermission> modules() {
        Map<String, StaffPermission> modules = new LinkedHashMap<>();
        modules.put("Agenda", StaffPermission.VIEW_AGENDA);
        modules.put("Pacientes", StaffPermission.VIEW_PATIENTS);
        modules.put("Expediente clínico", StaffPermission.VIEW_MEDICAL_RECORDS);
        modules.put("Tratamientos", StaffPermission.VIEW_TREATMENTS);
        modules.put("Caja", StaffPermission.VIEW_CASH);
        modules.put("Contabilidad (registro)", StaffPermission.VIEW_JOURNAL_ENTRIES);
        modules.put("Chatbot", StaffPermission.MANAGE_CHATBOT);
        modules.put("Inventario", StaffPermission.VIEW_INVENTORY);
        modules.put("Contabilidad completa y bancos", StaffPermission.MANAGE_BANK_ACCOUNTS);
        modules.put("Permisos del personal", StaffPermission.MANAGE_STAFF_PERMISSIONS);
        modules.put("Integraciones", StaffPermission.MANAGE_INTEGRATIONS);
        modules.put("Pagos con CoDi", StaffPermission.MANAGE_CODI_PAYMENTS);
        modules.put("Compras y lotes", StaffPermission.MANAGE_PURCHASES);
        modules.put("Reportes avanzados", StaffPermission.VIEW_ADVANCED_REPORTS);
        modules.put("Nómina", StaffPermission.VIEW_PAYROLL);
        modules.put("Respaldos", StaffPermission.MANAGE_CLINIC_BACKUPS);
        return modules;
    }

    static PlanCatalogResponse build() {
        List<PlanCatalogResponse.PlanItem> plans = ClinicPlanCatalog.all().stream()
                .map(PlanCatalogFactory::toItem)
                .toList();
        return new PlanCatalogResponse(plans, EXTRA_USER_MONTHLY_MXN, STORAGE_PACKAGES);
    }

    private static PlanCatalogResponse.PlanItem toItem(ClinicPlanDefinition plan) {
        List<String> included = MODULES.entrySet().stream()
                .filter(entry -> plan.includes(entry.getValue()))
                .map(Map.Entry::getKey)
                .toList();
        return new PlanCatalogResponse.PlanItem(
                plan.code().name(),
                plan.displayName(),
                MONTHLY_PRICE_MXN.get(plan.code()),
                plan.limits().includedUsers(),
                plan.limits().maxRooms(),
                plan.limits().includedStorageBytes(),
                plan.permissions().size(),
                included);
    }
}
