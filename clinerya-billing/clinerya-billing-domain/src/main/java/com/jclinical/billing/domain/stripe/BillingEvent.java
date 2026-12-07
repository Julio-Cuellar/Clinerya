package com.jclinical.billing.domain.stripe;

import com.jclinical.core.plan.ClinicPlanCode;
import java.time.Instant;
import java.util.UUID;

/**
 * Evento de facturación ya normalizado, sin tipos del SDK de Stripe. {@code clinicId} y
 * {@code planCode} salen de los metadatos que pone el servidor al crear el Checkout;
 * {@code amountPaidCents} y {@code currency} solo vienen en las facturas.
 */
public record BillingEvent(
        String eventId,
        BillingEventType type,
        Instant createdAt,
        String subscriptionId,
        String customerId,
        String invoiceId,
        UUID clinicId,
        ClinicPlanCode planCode,
        int extraUsers,
        long extraStorageBytes,
        long amountPaidCents,
        String currency) {

    public BillingEvent(String eventId, BillingEventType type, Instant createdAt, String subscriptionId,
                        String customerId, String invoiceId, UUID clinicId, ClinicPlanCode planCode,
                        int extraUsers, long extraStorageBytes) {
        this(eventId, type, createdAt, subscriptionId, customerId, invoiceId, clinicId, planCode,
                extraUsers, extraStorageBytes, 0L, null);
    }
}
