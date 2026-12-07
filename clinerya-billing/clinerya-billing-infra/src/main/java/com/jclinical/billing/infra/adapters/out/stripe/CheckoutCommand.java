package com.jclinical.billing.infra.adapters.out.stripe;

import com.jclinical.billing.infra.adapters.in.web.PlanCatalogFactory;
import com.jclinical.core.plan.ClinicPlanCode;
import com.jclinical.core.plan.ClinicPlanCatalog;
import java.util.UUID;

/**
 * Lo único que el cliente decide: plan, usuarios extra y paquete de almacenamiento (en GiB, 0 si
 * ninguno). El precio lo pone el servidor y el paquete debe existir en el catálogo.
 */
public record CheckoutCommand(UUID clinicId, ClinicPlanCode planCode, int extraUsers, int storageGib) {

    private static final long GIB = 1024L * 1024L * 1024L;

    public CheckoutCommand {
        if (clinicId == null || planCode == null) {
            throw new IllegalArgumentException("Se requiere la clinica y el plan.");
        }
        if (extraUsers < 0) {
            throw new IllegalArgumentException("Los usuarios extra no pueden ser negativos.");
        }
        if (storageGib != 0) {
            if (PlanCatalogFactory.storagePackageMonthlyMxn(storageGib).isEmpty()) {
                throw new IllegalArgumentException("Ese paquete de almacenamiento no existe.");
            }
            if (ClinicPlanCatalog.get(planCode).limits().unlimitedStorage()) {
                throw new IllegalArgumentException("Este plan ya incluye almacenamiento ilimitado.");
            }
        }
    }

    public CheckoutCommand(UUID clinicId, ClinicPlanCode planCode, int extraUsers) {
        this(clinicId, planCode, extraUsers, 0);
    }

    public long extraStorageBytes() {
        return storageGib * GIB;
    }
}
