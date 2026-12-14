package com.jclinical.payments.domain.issuance;

/** Origen de una orden de emision. */
public enum IssuanceKind {
    /** {@code appointment.request.resolved} con outcome {@code PAYMENT_REQUIRED}: crea el intento 1. */
    REQUEST_RESOLVED,
    /** {@code payment.retry.requested}: comando de Automation que crea el intento {@code n+1}. */
    RETRY_REQUESTED
}
