package com.jclinical.billing.domain.stripe;

/** Garantiza que una factura pagada se aplique una sola vez, aunque llegue en eventos distintos. */
public interface AppliedInvoicePort {

    /** @return true si la factura no estaba registrada y ahora queda marcada como aplicada */
    boolean markApplied(String invoiceId);
}
