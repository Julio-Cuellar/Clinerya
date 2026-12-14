package com.jclinical.payments.domain.ledger;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Ledger append-only {@code payments.payment_transactions} (M-casos). No existe operación de
 * actualización ni de borrado: una fila escrita nunca cambia (la clase la decide la primera
 * escritura). Los efectos corren en la transacción del llamador.
 */
public interface PaymentLedgerPort {

    /**
     * Inserta la transacción si no existe. Idempotente por {@code transaction_id} (I4): una fila
     * igual devuelve {@link LedgerAppendResult#ALREADY_RECORDED}. Una PRIMARY cuando el intent ya
     * tiene otra devuelve {@link LedgerAppendResult#PRIMARY_TAKEN} sin insertar.
     *
     * @throws LedgerImmutableFieldMismatchException si el {@code transaction_id} existe con campos
     *         inmutables distintos
     */
    LedgerAppendResult append(PaymentTransaction transaction);

    Optional<PaymentTransaction> find(String transactionId);

    Optional<PaymentTransaction> findPrimary(UUID intentId);

    List<PaymentTransaction> findByIntent(UUID intentId);
}
