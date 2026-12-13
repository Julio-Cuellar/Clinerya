package com.jclinical.payments.domain.review;

/** El override D5 o el cierre sin pago incumple una precondición del plan (§4, O-Q). */
public class OverrideRejectedException extends IllegalStateException {

    public enum Reason {
        /** El intent no está en {@code REVIEW_REQUIRED}. */
        INTENT_NOT_IN_REVIEW,
        /** No hay transacción {@code PRIMARY} en el ledger ni {@code paid_at}/{@code paid_amount_cents} en el intent. */
        NO_SETTLED_PAYMENT,
        /** El caso cuelga de una transacción que no es la primaria (duplicada o tardía). */
        CASE_NOT_ON_PRIMARY,
        /** El caso ya tiene una disposición contable incompatible con confirmar la cita. */
        DISPOSITION_CONFLICT,
        /** Se quiere cerrar como «no liquidó» un intent que sí tiene dinero registrado. */
        SETTLED_PAYMENT_EXISTS
    }

    private final transient Reason reason;

    public OverrideRejectedException(Reason reason) {
        super("Operación rechazada: " + reason);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
