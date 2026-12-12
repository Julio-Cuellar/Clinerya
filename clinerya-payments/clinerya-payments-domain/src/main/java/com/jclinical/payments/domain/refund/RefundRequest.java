package com.jclinical.payments.domain.refund;

/** Orden de reembolso: la llave idempotente la elige quien llama (p. ej. el id de la solicitud del administrador). */
public record RefundRequest(String idempotencyKey, String transactionId, long amountCents, String currency,
                            String externalReference) {

    public RefundRequest {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("idempotencyKey es obligatoria");
        }
        if (transactionId == null || transactionId.isBlank()) {
            throw new IllegalArgumentException("transactionId es obligatorio");
        }
        if (amountCents <= 0) {
            throw new IllegalArgumentException("El monto del reembolso debe ser positivo");
        }
        if (currency == null || !currency.matches("[A-Z]{3}")) {
            throw new IllegalArgumentException("currency debe ser un código de 3 letras mayúsculas");
        }
    }
}
