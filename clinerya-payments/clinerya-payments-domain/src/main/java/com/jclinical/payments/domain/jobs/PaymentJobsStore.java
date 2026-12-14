package com.jclinical.payments.domain.jobs;

import com.jclinical.payments.domain.intent.PaymentIntentStatus;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Persistencia de B12 sobre {@code payments.payment_intents} y la bandeja {@code pey_webhook_inbox}. Ningun metodo
 * mantiene bloqueos de fila entre llamadas: varias instancias pueden correr los jobs a la vez y se serializan por
 * compare-and-set por fila ({@link #transition}), de modo que solo quien gana produce efectos (I3). Nunca llama a
 * otro modulo ni a Pey.
 */
public interface PaymentJobsStore {

    /**
     * @return hasta {@code limit} intents en {@code status} cuyo {@code updated_at} es estrictamente anterior a
     *         {@code updatedBefore}, los mas antiguos primero (lectura simple, sin bloqueo)
     */
    List<JobIntent> findStale(PaymentIntentStatus status, Instant updatedBefore, int limit);

    /**
     * @return hasta {@code limit} intents {@code ISSUED} cuyo {@code expires_at} es estrictamente anterior a
     *         {@code expiresBefore}, los mas antiguos primero (lectura simple, sin bloqueo)
     */
    List<JobIntent> findIssuedExpiredBefore(Instant expiresBefore, int limit);

    /**
     * CAS {@code UPDATE … SET status = :next, failure_reason = :reason WHERE id = :id AND status = :expected}.
     *
     * @param reason codigo normalizado para {@code failure_reason} (sin datos personales)
     * @return {@code true} si actualizo exactamente 1 fila
     */
    boolean transition(UUID intentId, PaymentIntentStatus expected, PaymentIntentStatus next, String reason);

    /** B12 CAS de huérfano. El adaptador H3 verifica lease/call_started_at y actualiza intent + job atómicamente. */
    default boolean closeOrphan(UUID intentId, PaymentIntentStatus expected, PaymentIntentStatus next, String reason,
                                Instant staleBefore, Instant now) {
        return transition(intentId, expected, next, reason);
    }

    /**
     * §4 (fila {@code ISSUED → EXPIRED}): {@code true} si hay una fila de la bandeja {@code RECEIVED} o {@code FAILED}
     * para ese cobro o para ese intent ({@code intent_ref}), o una fila {@code UNPARSEABLE} sin resolver cuyo cuerpo
     * menciona el cobro o el intent. Mientras exista, el intent no se cierra.
     *
     * @param chargeId cobro de Pey; puede ser nulo (solo se mira el intent)
     */
    boolean hasUnresolvedInbox(UUID intentId, String chargeId);

    /**
     * Inserta en la bandeja una fila {@code RECEIVED} para el pago, salvo que la transaccion ya este en ella.
     * Idempotente: dos instancias que lo intenten a la vez insertan una sola fila.
     *
     * @return {@code true} si inserto la fila
     */
    boolean recordMissedPayment(MissedPayment payment);

    /** @return conteo y antiguedad del mas antiguo por estado (solo estados con intents) */
    Map<PaymentIntentStatus, StatusStat> statusStats();
}
