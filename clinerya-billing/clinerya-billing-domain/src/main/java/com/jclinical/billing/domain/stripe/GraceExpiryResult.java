package com.jclinical.billing.domain.stripe;

/** Resultado de una corrida de vencimiento de gracia: planes pasados a LAPSED y fallos aislados. */
public record GraceExpiryResult(int expired, int failed) {
}
