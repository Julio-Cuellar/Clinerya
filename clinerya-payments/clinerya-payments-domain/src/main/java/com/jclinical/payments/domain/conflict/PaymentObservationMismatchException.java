package com.jclinical.payments.domain.conflict;

/** El pago no corresponde al cobro del intent (otro {@code chargeId}): nunca se confirma solo por monto (§9). */
public class PaymentObservationMismatchException extends IllegalArgumentException {

    public PaymentObservationMismatchException(String message) {
        super(message);
    }
}
