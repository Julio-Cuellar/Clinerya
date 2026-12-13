package com.jclinical.payments.domain.ledger;

/** Clase de una transacción en el ledger (columna {@code transaction_class}). */
public enum TransactionClass {
    /** El primer pago aceptado de un intent (a lo sumo uno por intent). */
    PRIMARY,
    /** Segundo pago (otro {@code transaction_id}) sobre un cobro que ya tenía transacción primaria. */
    DUPLICATE,
    /** Pago fuera de vigencia o sobre un intent que ya no cobra. */
    LATE
}
