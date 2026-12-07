package com.jclinical.billing.domain.stripe;

/** Resultado de una conciliación: suscripciones revisadas, corregidas y con fallo aislado. */
public record ReconcileResult(int checked, int corrected, int failed) {
}
