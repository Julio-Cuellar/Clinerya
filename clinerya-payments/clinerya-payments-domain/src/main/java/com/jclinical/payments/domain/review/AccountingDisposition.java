package com.jclinical.payments.domain.review;

/**
 * Disposición contable de una transacción liquidada (primaria, duplicada o tardía). Gate-P exige
 * una aprobada y probada para cada una; el tratamiento concreto lo decide Contabilidad (Q-L7).
 */
public enum AccountingDisposition {
    /** Se registra como ticket y asiento normales. */
    TICKET_AND_ENTRY,
    /** Se lleva a una cuenta transitoria hasta resolverla. */
    TRANSITORY_ACCOUNT,
    /** Procedimiento manual documentado fuera del sistema. */
    MANUAL_PROCEDURE,
    /** Se devuelve al pagador (se vincula con {@code payment_refunds}). */
    REFUND
}
