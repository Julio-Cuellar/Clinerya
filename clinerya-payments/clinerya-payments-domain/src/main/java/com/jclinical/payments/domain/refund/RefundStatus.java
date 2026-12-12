package com.jclinical.payments.domain.refund;

/** Resultado de un reembolso. {@code REQUESTED → COMPLETED | FAILED} (CAS); los dos finales son terminales. */
public enum RefundStatus { REQUESTED, COMPLETED, FAILED }
