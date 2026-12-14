package com.jclinical.payments.domain.conflict;

import com.jclinical.payments.domain.intent.PaymentIntentStatus;

/** El pago llegó cuando el intent no tiene aún un cobro emitido: se deja {@code RECEIVED} y se reprocesa (F-04). */
public class PaymentNotApplicableException extends IllegalStateException {

    public PaymentNotApplicableException(PaymentIntentStatus status) {
        super("El intent está en " + status + ": el cobro aún no existe y el webhook debe quedar RECEIVED hasta ISSUED");
    }
}
