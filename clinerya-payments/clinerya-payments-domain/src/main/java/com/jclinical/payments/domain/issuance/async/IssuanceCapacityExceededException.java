package com.jclinical.payments.domain.issuance.async;

/**
 * La aceptacion no pudo reservar cupo de cola. No se escribio nada (la transaccion revirtio): el intake debe pausar
 * la entrega y conservar el mensaje durable <b>sin</b> mandarlo a retry/DLQ.
 */
public class IssuanceCapacityExceededException extends RuntimeException {
    private final InsertJobResult reason;

    public IssuanceCapacityExceededException(InsertJobResult reason) {
        super("Cupo de cola de emision agotado: " + reason);
        this.reason = reason;
    }

    public InsertJobResult reason() {
        return reason;
    }
}
