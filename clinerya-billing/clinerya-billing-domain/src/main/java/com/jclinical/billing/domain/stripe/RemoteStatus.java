package com.jclinical.billing.domain.stripe;

/** Estado de una suscripción en Stripe, reducido a lo que importa para el acceso de la clínica. */
public enum RemoteStatus {
    /** active o trialing. */
    HEALTHY,
    /** past_due o unpaid: el cobro falló. */
    PAST_DUE,
    /** canceled o incomplete_expired. */
    CANCELED,
    /** Cualquier otro (incomplete, paused…): no se cambia nada. */
    OTHER
}
