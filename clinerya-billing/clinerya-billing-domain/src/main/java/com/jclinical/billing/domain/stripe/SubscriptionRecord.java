package com.jclinical.billing.domain.stripe;

import com.jclinical.core.plan.ClinicPlanCode;
import java.time.Instant;
import java.util.UUID;

/**
 * Instantánea local de una suscripción de Stripe. {@code lastStateEventAt} solo avanza con
 * eventos que cambian el estado del plan (no con los de enlace) y sirve para descartar los
 * que llegan fuera de orden.
 */
public record SubscriptionRecord(
        String subscriptionId,
        UUID clinicId,
        String customerId,
        ClinicPlanCode planCode,
        int extraUsers,
        long extraStorageBytes,
        Instant lastStateEventAt,
        Instant graceUntil) {
}
