package com.jclinical.payments.domain.ledger;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Una transacción liquidada en el ledger append-only {@code payments.payment_transactions}.
 * Montos en centavos enteros (I1); {@code paidAt} es el instante UTC que informa Pey. Los campos
 * inmutables son todos menos {@code transactionClass} y {@code source}: la clase la decide la
 * primera escritura y nunca cambia.
 */
public record PaymentTransaction(
        String transactionId,
        UUID intentId,
        UUID clinicId,
        String chargeId,
        long amountCents,
        String currency,
        Instant paidAt,
        TransactionClass transactionClass,
        LedgerSource source) {

    public PaymentTransaction {
        if (transactionId == null || transactionId.isBlank()) {
            throw new IllegalArgumentException("transactionId es obligatorio");
        }
        Objects.requireNonNull(intentId, "intentId");
        Objects.requireNonNull(clinicId, "clinicId");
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
        Objects.requireNonNull(transactionClass, "transactionClass");
        Objects.requireNonNull(source, "source");
    }

    /** @return copia con otra clase (para reclasificar antes de escribir; el ledger nunca se actualiza). */
    public PaymentTransaction withClass(TransactionClass newClass) {
        return new PaymentTransaction(transactionId, intentId, clinicId, chargeId, amountCents, currency, paidAt,
                newClass, source);
    }

    /**
     * @return nombres (nunca valores) de los campos inmutables que difieren de {@code other}; vacío
     *         si coinciden. Se usa para fallar explícitamente ante un mismo {@code transactionId}
     *         con datos distintos.
     */
    public List<String> differingImmutableFields(PaymentTransaction other) {
        List<String> diff = new ArrayList<>();
        if (!intentId.equals(other.intentId)) diff.add("intentId");
        if (!clinicId.equals(other.clinicId)) diff.add("clinicId");
        if (!chargeId.equals(other.chargeId)) diff.add("chargeId");
        if (amountCents != other.amountCents) diff.add("amountCents");
        if (!currency.equals(other.currency)) diff.add("currency");
        if (!paidAt.equals(other.paidAt)) diff.add("paidAt");
        return diff;
    }
}
