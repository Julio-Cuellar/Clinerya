package com.jclinical.payments.domain.intent;

/**
 * Se intentó una transición de estado que la máquina de estados del intent (§4) no permite.
 * El mensaje solo contiene nombres de estado: no lleva ids de pacientes ni de cobros.
 */
public class IllegalPaymentIntentTransitionException extends IllegalStateException {

    private final transient PaymentIntentStatus from;
    private final transient PaymentIntentStatus to;

    public IllegalPaymentIntentTransitionException(PaymentIntentStatus from, PaymentIntentStatus to) {
        super("Transición ilegal del intent de pago: " + from + " -> " + to);
        this.from = from;
        this.to = to;
    }

    /** Transición a {@code REVIEW_REQUIRED} que el motivo no permite. */
    public IllegalPaymentIntentTransitionException(PaymentIntentStatus from, PaymentIntentStatus to, ReviewTrigger trigger) {
        super("Transición ilegal del intent de pago: " + from + " -> " + to + " por " + trigger);
        this.from = from;
        this.to = to;
    }

    public PaymentIntentStatus from() {
        return from;
    }

    public PaymentIntentStatus to() {
        return to;
    }
}
