package com.jclinical.payments.domain.refund;

/** La llave idempotente ya existe con transacción, monto o moneda distintos: falla explícitamente. */
public class RefundIdempotencyConflictException extends IllegalStateException {

    public RefundIdempotencyConflictException(String key) {
        super("La llave idempotente " + key + " ya existe con datos distintos");
    }
}
