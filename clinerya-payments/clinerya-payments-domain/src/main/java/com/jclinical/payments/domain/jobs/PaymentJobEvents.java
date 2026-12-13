package com.jclinical.payments.domain.jobs;

/**
 * Eventos de salida de los jobs de B12 hacia Automation. Cada metodo escribe en la <b>misma transaccion</b> del CAS
 * que lo origina (outbox, I5) y usa un {@code eventId} determinista: el mismo hecho produce siempre el mismo id y el
 * consumidor lo deduplica (I6). Sin datos personales (I9).
 */
public interface PaymentJobEvents {

    /**
     * {@code payment.codi.suspended(requestId, intentId, attemptNumber, reason)}: el intent sigue vivo y bloqueando
     * reintentos; Automation solo avisa al paciente que se verifica su pago.
     */
    void suspended(JobIntent intent, String reason);

    /**
     * {@code payment.codi.failed(requestId, intentId, attemptNumber, reason)}: el intent llego a un estado terminal con
     * reintento seguro ({@code ISSUE_FAILED} o {@code CLOSED}); Automation libera el hold y avisa al paciente (A4).
     */
    void failed(JobIntent intent, String reason);
}
