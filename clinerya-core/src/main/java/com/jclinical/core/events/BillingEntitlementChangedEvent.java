package com.jclinical.core.events;

import java.time.Instant;
import java.util.UUID;

/** El plan de una clínica cambió de plan, estado o extras, por Stripe o por asignación manual. */
public record BillingEntitlementChangedEvent(
        String sourceEventId,
        UUID clinicId,
        String planCode,
        String status,
        String previousPlanCode,
        String previousStatus,
        int extraUsers,
        long extraStorageBytes,
        Instant occurredAt) {
}
