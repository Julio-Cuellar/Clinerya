package com.jclinical.payments.domain.issuance.async;

import java.time.Duration;

/**
 * Metricas de la emision asincrona. Etiquetas de cardinalidad acotada: solo {@code provider}, {@code outcome},
 * {@code channel}; nunca clinica, intent, paciente ni UUID. Implementacion de Micrometer en infra; {@link #NOOP}
 * para pruebas.
 */
public interface IssuanceMetricsPort {

    IssuanceMetricsPort NOOP = new IssuanceMetricsPort() { };

    default void accepted() { }

    /** @param scope {@code GLOBAL} o {@code CLINIC} (sin id de clinica) */
    default void capacityRejected(String scope) { }

    /** Duracion de {@code createCharge}; {@code outcome} en {ACCEPTED, REJECTED, UNKNOWN}. */
    default void chargeCall(Duration elapsed, String outcome) { }

    default void leasesRecovered(int count) { }

    default void unknown() { }

    default void lateReceipt(String result) { }

    default void deliverySuppressed(String reason) { }
}
