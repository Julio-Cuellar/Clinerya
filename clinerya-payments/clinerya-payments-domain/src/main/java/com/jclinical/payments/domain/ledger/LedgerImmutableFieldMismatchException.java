package com.jclinical.payments.domain.ledger;

import java.util.List;

/**
 * El {@code transaction_id} ya está en el ledger con campos inmutables distintos. Es un error
 * explícito (el ledger nunca se corrige ni se pisa); el mensaje nombra los campos, no sus valores.
 */
public class LedgerImmutableFieldMismatchException extends IllegalStateException {

    private final transient List<String> fields;

    public LedgerImmutableFieldMismatchException(String transactionId, List<String> fields) {
        super("La transacción " + transactionId + " ya existe en el ledger con campos distintos: " + fields);
        this.fields = List.copyOf(fields);
    }

    public List<String> fields() {
        return fields;
    }
}
