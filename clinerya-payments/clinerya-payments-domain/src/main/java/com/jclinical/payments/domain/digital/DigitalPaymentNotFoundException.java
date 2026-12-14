package com.jclinical.payments.domain.digital;

/** Intent inexistente o perteneciente a otra clínica. */
public final class DigitalPaymentNotFoundException extends RuntimeException {
    public DigitalPaymentNotFoundException() {
        super("El pago digital no existe en esta clínica.");
    }
}
