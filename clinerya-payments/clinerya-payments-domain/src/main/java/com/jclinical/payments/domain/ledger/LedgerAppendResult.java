package com.jclinical.payments.domain.ledger;

/** Resultado de {@link PaymentLedgerPort#append}. */
public enum LedgerAppendResult {
    /** Se insertó una fila nueva. */
    APPENDED,
    /** Ya existía el mismo {@code transaction_id} con los mismos campos inmutables: no se tocó nada. */
    ALREADY_RECORDED,
    /** Se intentó una PRIMARY pero el intent ya tiene otra: no se insertó nada. */
    PRIMARY_TAKEN
}
