package com.jclinical.payments.domain.intent;

/**
 * Motivo por el que un intent pasa a {@link PaymentIntentStatus#REVIEW_REQUIRED}. La tabla de pares
 * ({@link PaymentIntentTransitions#isAllowed}) no distingue motivos; este enum sí:
 * {@code PAID → REVIEW_REQUIRED} solo es legal ante {@link #SLOT_LOST}, y un segundo pago
 * ({@link #DUPLICATE_PAYMENT}) nunca cambia el estado (plan v4.19 §4, último párrafo, y E2).
 */
public enum ReviewTrigger {
    /** El horario se perdió y hay dinero registrado. */
    SLOT_LOST,
    /** Monto o moneda distintos del cobro. */
    AMOUNT_MISMATCH,
    /** Pago con {@code paidAt} posterior a la vigencia. */
    LATE_PAYMENT,
    /** Segundo pago con otro {@code transaction_id}: solo ledger y caso, jamás un cambio de estado. */
    DUPLICATE_PAYMENT,
    /** El antifraude resolvió REVIEW/BLOCK tras el pago. */
    FRAUD_REVIEW,
    /** El antifraude no respondió a tiempo (B12). */
    FRAUD_TIMEOUT,
    /** Conciliación no concluyente (Q-P1). */
    RECONCILIATION
}
