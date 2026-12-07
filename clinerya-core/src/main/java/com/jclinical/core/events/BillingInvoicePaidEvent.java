package com.jclinical.core.events;

import java.time.Instant;
import java.util.UUID;

/**
 * Una factura de suscripción de Clinerya quedó pagada en Stripe. {@code sourceEventId} es estable por
 * factura ("stripe-invoice:in_...") para que Contabilidad pueda ignorar reenvíos. Una factura de
 * prueba tiene {@code amountPaidCents} igual a 0 y no genera asiento.
 */
public record BillingInvoicePaidEvent(
        String sourceEventId,
        UUID clinicId,
        String subscriptionId,
        String invoiceId,
        String planCode,
        long amountPaidCents,
        String currency,
        Instant paidAt) {
}
