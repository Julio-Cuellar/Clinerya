package com.jclinical.payments.domain.events;

import com.jclinical.payments.domain.fraud.FraudAssessmentPort.FraudAssessmentRequested;

/**
 * Outbox de Payments para los eventos de B8/B9 que no son {@code confirmed} (este lo encola
 * {@link com.jclinical.payments.domain.review.PaymentOutboxPort}). Cada método escribe en la <b>misma
 * transacción</b> del cambio de estado que lo origina (I5, D-5): no publica nada por sí mismo ni llama al broker; si
 * la transacción se revierte, el evento desaparece con ella.
 */
public interface PaymentEventsPort {

    /**
     * Encola {@code fraud.assessment.requested} (evaluación POST_WEBHOOK, contrato antifraude v1.0). Idempotencia:
     * el {@code eventId} es determinista por (intent, transacción) — {@link DeterministicIds#requestedEventId}.
     */
    void enqueueFraudAssessmentRequested(FraudAssessmentRequested event);

    /**
     * Encola {@code payment.codi.suspended}. Idempotencia: el {@code eventId} es determinista por (intent, motivo)
     * — {@link DeterministicIds#suspendedEventId}.
     */
    void enqueueSuspended(SuspendedPayment event);
}
