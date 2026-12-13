package com.jclinical.payments.domain.conflict;

import com.jclinical.payments.domain.ledger.LedgerSource;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Un pago liquidado que Pey informó (webhook o {@code getCharge}), ya vinculado a un intent. Monto
 * en centavos, {@code paidAt} instante UTC de Pey (la elegibilidad temporal se decide con él, nunca
 * con la cabecera del webhook ni con el orden de procesamiento).
 */
public record PaymentObservation(
        UUID intentId,
        String transactionId,
        String chargeId,
        long amountCents,
        String currency,
        Instant paidAt,
        LedgerSource source) {

    public PaymentObservation {
        Objects.requireNonNull(intentId, "intentId");
        if (transactionId == null || transactionId.isBlank()) {
            throw new IllegalArgumentException("transactionId es obligatorio");
        }
        if (chargeId == null || chargeId.isBlank()) {
            throw new IllegalArgumentException("chargeId es obligatorio");
        }
        if (amountCents < 0) {
            throw new IllegalArgumentException("amountCents no puede ser negativo");
        }
        if (currency == null || !currency.matches("[A-Z]{3}")) {
            throw new IllegalArgumentException("currency debe ser un código de 3 letras mayúsculas");
        }
        Objects.requireNonNull(paidAt, "paidAt");
        Objects.requireNonNull(source, "source");
    }
}
