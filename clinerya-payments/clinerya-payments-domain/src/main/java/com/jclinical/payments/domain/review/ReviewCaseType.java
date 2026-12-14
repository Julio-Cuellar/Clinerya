package com.jclinical.payments.domain.review;

/**
 * Tipo de un caso de revisión ({@code payment_review_cases.case_type}). En base solo se valida el
 * formato (mayúsculas y guiones bajos): B9 y B12 pueden añadir tipos sin migración.
 */
public enum ReviewCaseType {
    /** El horario se perdió y hay dinero registrado (D-2, D-3). */
    SLOT_LOST,
    /** Monto o moneda distintos del cobro. */
    AMOUNT_MISMATCH,
    /** Segundo pago con otro {@code transaction_id} (E2, F-09). */
    DUPLICATE,
    /** Pago posterior a la vigencia o sobre un intent que ya no cobra. */
    LATE,
    /** Pago sobre un intent cancelado, con cualquier {@code paidAt} (N-16). */
    LATE_CANCELLED,
    /** El antifraude no respondió en X min (R-04c). */
    FRAUD_TIMEOUT,
    /** El antifraude resolvió REVIEW tras el pago. */
    FRAUD_REVIEW,
    /** El antifraude resolvió BLOCK tras el pago con dinero recibido (D-6). */
    FRAUD_BLOCK,
    /** Fallo de booking tras PAID distinto de SLOT_LOST (N-17/N-19, F-01). */
    BOOKING_FAILED,
    /** Conciliación manual: dinero o estado que ningún otro tipo describe. */
    RECONCILIATION
}
