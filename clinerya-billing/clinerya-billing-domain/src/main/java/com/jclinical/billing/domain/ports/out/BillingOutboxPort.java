package com.jclinical.billing.domain.ports.out;

/**
 * Bandeja de salida transaccional: el evento se guarda en la misma transacción que el cambio de
 * estado y un despachador lo publica después, así que nunca se pierde ni se publica sin su cambio.
 */
public interface BillingOutboxPort {

    void enqueue(String routingKey, Object event);
}
