package com.jclinical.billing.infra.adapters.out.stripe;

import com.jclinical.core.plan.ClinicPlanCode;
import java.util.UUID;

/** Lo único que el cliente decide: qué plan y cuántos usuarios extra. El precio lo pone el servidor. */
public record CheckoutCommand(UUID clinicId, ClinicPlanCode planCode, int extraUsers) {

    public CheckoutCommand {
        if (clinicId == null || planCode == null) {
            throw new IllegalArgumentException("Se requiere la clinica y el plan.");
        }
        if (extraUsers < 0) {
            throw new IllegalArgumentException("Los usuarios extra no pueden ser negativos.");
        }
    }
}
