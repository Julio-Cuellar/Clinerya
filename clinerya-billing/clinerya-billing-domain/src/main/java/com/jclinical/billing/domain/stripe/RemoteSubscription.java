package com.jclinical.billing.domain.stripe;

import com.jclinical.core.plan.ClinicPlanCode;

/** Lo que Stripe dice hoy de una suscripción, con su última factura y los metadatos de plan. */
public record RemoteSubscription(
        String subscriptionId,
        RemoteStatus status,
        String latestInvoiceId,
        boolean latestInvoicePaid,
        ClinicPlanCode planCode,
        int extraUsers,
        long extraStorageBytes) {
}
