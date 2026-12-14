package com.jclinical.payments.domain.review;

/**
 * Outbox de Payments (I5). B8 lo implementa; mientras no exista, la integración aporta un doble.
 * Cada método escribe en la <b>misma transacción</b> del cambio de estado que lo origina: no publica
 * nada por sí mismo ni llama a un broker.
 */
public interface PaymentOutboxPort {

    /**
     * Encola {@code payment.codi.confirmed} para el intent que acaba de pasar a {@code PAID} por el
     * override D5. Idempotencia: el override solo ocurre una vez por CAS, de modo que el id del evento
     * puede derivarse de {@code intentId}.
     */
    void enqueueConfirmed(ConfirmedPayment event);
}
