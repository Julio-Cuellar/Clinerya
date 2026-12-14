package com.jclinical.payments.domain.intent;

import com.jclinical.payments.domain.ledger.PaymentTransaction;

import java.util.UUID;

/**
 * Escrituras de B8/B9 sobre {@code payments.payment_intents} que mueven el estado y a la vez dejan el cobro
 * primario en las columnas del intent ({@code pey_transaction_id}, {@code paid_amount_cents}, {@code paid_at};
 * Gate 1, plan §5 M-casos). Todo es compare-and-set sobre una fila (I3) y corre en la transacción del llamador;
 * ninguna escribe {@code payment_transactions} (eso es del ledger de B14).
 */
public interface IntentSettlementPort {

    /**
     * {@code RISK_PENDING → PAID} guardando el cobro primario en las columnas del intent (el {@code CHECK}
     * {@code ck_payment_intents_paid_has_amount} las exige) y limpiando {@code failure_reason}.
     *
     * @return {@code true} si actualizó exactamente 1 fila (el intent seguía en {@code RISK_PENDING})
     */
    boolean markPaid(UUID intentId, PaymentTransaction primary);

    /**
     * {@code expected → REVIEW_REQUIRED} con {@code failure_reason}. Si {@code primary} no es nulo, completa las
     * columnas de cobro que aún estén vacías (nunca sobrescribe).
     *
     * @param failureReason código normalizado (sin datos personales)
     * @param primary transacción primaria conocida, o {@code null} si no se conoce (monto desconocido)
     * @return {@code true} si actualizó exactamente 1 fila
     */
    boolean markReviewRequired(UUID intentId, PaymentIntentStatus expected, String failureReason,
                               PaymentTransaction primary);
}
