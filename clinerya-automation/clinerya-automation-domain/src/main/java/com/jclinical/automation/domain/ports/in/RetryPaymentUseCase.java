package com.jclinical.automation.domain.ports.in;

import java.util.UUID;

/** Accion de reintento de pago (A4; A6 la expone al chatbot): unica via por la que nace un intento {@code n+1}. */
public interface RetryPaymentUseCase {

    enum RetryResult {
        /** Comando {@code payment.retry.requested} emitido; la solicitud volvio a {@code AWAITING_PAYMENT}. */
        REQUESTED,
        /** El horario ya no esta libre: la solicitud sigue en {@code PAYMENT_FAILED} y se aviso al paciente. */
        SLOT_UNAVAILABLE
    }

    /**
     * En una sola TX: bloqueo del medico, hold nuevo con el {@code start/end} vigentes de la solicitud y TTL =
     * ventana de pago, CAS {@code PAYMENT_FAILED -> AWAITING_PAYMENT} ({@code hold_id} nuevo, {@code activeAttempt = n+1},
     * {@code activeIntentId} impuesto, {@code valid_until} nuevo) y outbox de {@code payment.retry.requested}.
     *
     * @throws IllegalStateException si la solicitud no esta en {@code PAYMENT_FAILED} o el CAS se perdio
     * @throws IllegalArgumentException si la solicitud no existe en la clinica
     */
    RetryResult retry(UUID clinicId, UUID requestId);
}
