package com.jclinical.payments.domain.ledger;

import java.util.List;

/**
 * Fuente de transacciones de la bandeja M3 que aún no están en el ledger, en orden de llegada
 * ({@code received_at}, {@code webhook_id}). Solo devuelve eventos de pago liquidado.
 */
public interface InboxTransactionSource {

    /** @return hasta {@code maxRows} filas pendientes, la más antigua primero. */
    List<InboxTransaction> pending(int maxRows);
}
