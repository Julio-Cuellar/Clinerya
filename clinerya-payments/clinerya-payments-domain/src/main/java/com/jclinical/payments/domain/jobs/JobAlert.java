package com.jclinical.payments.domain.jobs;

/** Alertas operativas de los jobs de B12 (D-7). */
public enum JobAlert {
    /** Hay intents en {@code ISSUING} por encima del plazo de huerfano. */
    ISSUING_STUCK,
    /** {@code RISK_PENDING} lleva mas de la cota de D-7 (5 min). */
    RISK_PENDING_STUCK,
    /** {@code UNKNOWN} sin resolver por encima del umbral. */
    UNKNOWN_STUCK
}
