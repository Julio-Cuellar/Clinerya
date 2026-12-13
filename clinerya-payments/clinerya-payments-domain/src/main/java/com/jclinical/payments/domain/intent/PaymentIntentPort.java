package com.jclinical.payments.domain.intent;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Lectura y compare-and-set de {@code payments.payment_intents} que necesitan los casos y los
 * conflictos duros. Toda escritura de estado es un {@code UPDATE … WHERE status = :esperado}
 * verificando filas afectadas (I3); la fila del intent es el último recurso del orden de §6.1.
 */
public interface PaymentIntentPort {

    /**
     * Lee el intent con {@code SELECT … FOR UPDATE} (serializa dos pagos simultáneos del mismo
     * intent, E2) y resuelve {@link IntentSnapshot#primaryTransactionId()}: ledger primero, luego la
     * columna {@code pey_transaction_id}.
     */
    Optional<IntentSnapshot> lockAndFind(UUID intentId);

    /**
     * @return {@code true} si actualizó exactamente 1 fila (el intent estaba en {@code expected}).
     *         Solo quien obtiene {@code true} produce efectos.
     */
    boolean compareAndSetStatus(UUID intentId, PaymentIntentStatus expected, PaymentIntentStatus next);

    /**
     * Igual que {@link #compareAndSetStatus(UUID, PaymentIntentStatus, PaymentIntentStatus)} pero fija
     * {@code failure_reason} en la misma sentencia, de modo que la causa nunca queda separada del
     * estado (H3). La causa es un código, nunca datos personales.
     */
    boolean compareAndSetStatus(UUID intentId, PaymentIntentStatus expected, PaymentIntentStatus next,
            String failureReason);

    /**
     * Override D5 (B11): {@code REVIEW_REQUIRED → PAID} por compare-and-set, solo si el intent ya
     * tiene un pago liquidado y registrado (una transacción {@code PRIMARY} en el ledger o
     * {@code paid_at}/{@code paid_amount_cents}); completa esas columnas desde la transacción primaria
     * si faltan, porque {@code PAID} las exige (CHECK). La misma guarda va en el {@code WHERE}
     * (defensa en profundidad).
     *
     * @return {@code true} si actualizó exactamente 1 fila
     */
    boolean overrideReviewToPaid(UUID intentId);

    /**
     * @return hasta {@code limit} intents en {@code REVIEW_REQUIRED} sin ningún caso de revisión (F-06),
     *         los más antiguos primero
     */
    List<IntentSnapshot> findReviewRequiredWithoutCase(int limit);
}
