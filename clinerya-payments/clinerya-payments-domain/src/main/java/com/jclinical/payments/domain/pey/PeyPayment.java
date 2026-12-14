package com.jclinical.payments.domain.pey;

import java.time.Instant;
import java.util.Objects;

/**
 * Transacción PAID de Pey sobre un cobro.
 *
 * @param transactionId ULID de la transacción de Pey
 * @param amountCents monto pagado en centavos de MXN (convertido de pesos de forma exacta)
 * @param paidAt instante de pago en UTC ({@code datePaid} de Pey, en segundos)
 */
public record PeyPayment(String transactionId, long amountCents, Instant paidAt) {
    public PeyPayment {
        if (transactionId == null || transactionId.isBlank() || amountCents <= 0)
            throw new IllegalArgumentException("Datos del pago incompletos");
        Objects.requireNonNull(paidAt, "paidAt es obligatorio");
    }
}
