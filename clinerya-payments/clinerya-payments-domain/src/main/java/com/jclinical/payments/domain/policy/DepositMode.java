package com.jclinical.payments.domain.policy;

/** Cómo se calcula el anticipo de una clínica. Coincide con {@code deposit_policies.mode}. */
public enum DepositMode {
    /** Monto fijo en centavos. */
    FIXED,
    /** Porcentaje del total del servicio, en puntos base (1 pb = 0,01 %). */
    PERCENT
}
