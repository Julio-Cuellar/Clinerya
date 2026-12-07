package com.jclinical.billing.domain.stripe;

/** Eventos de Stripe que el dominio entiende. Solo INVOICE_PAID puede conceder plan. */
public enum BillingEventType {
    INVOICE_PAID,
    INVOICE_PAYMENT_FAILED,
    SUBSCRIPTION_DELETED,
    CHECKOUT_COMPLETED,
    SUBSCRIPTION_UPDATED
}
