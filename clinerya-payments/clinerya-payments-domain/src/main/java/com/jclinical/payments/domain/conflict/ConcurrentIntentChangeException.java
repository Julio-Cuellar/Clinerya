package com.jclinical.payments.domain.conflict;

import com.jclinical.payments.domain.intent.PaymentIntentStatus;

import java.util.UUID;

/**
 * El compare-and-set del intent perdió contra otra transacción y el estado actual no es el
 * esperado. Revierte la transacción completa; el llamador (o el reintento del mensaje) vuelve a
 * evaluar con el estado nuevo.
 */
public class ConcurrentIntentChangeException extends IllegalStateException {

    public ConcurrentIntentChangeException(UUID intentId, PaymentIntentStatus expected, PaymentIntentStatus actual) {
        super("El intent " + intentId + " cambió de estado: se esperaba " + expected + " y está en " + actual);
    }
}
