package com.jclinical.payments.domain.refund;

/** El reembolso (nuevo o ya existente por su llave) y si se creó en esta llamada. */
public record RefundResult(PaymentRefund refund, boolean created) {
}
