package com.jclinical.automation.domain.service;

import com.jclinical.automation.domain.model.AppointmentRequest;

import java.util.UUID;

/**
 * Regla de adopcion de eventos de pago (N-18, C-4), sin supuesto de orden (I6). Compara el evento con el intento
 * activo de la solicitud ({@code activeAttempt}, {@code activeIntentId}):
 * <ul>
 *   <li>{@code attemptNumber} mayor: {@link Decision#ADOPT}; el evento se aplica y fija el intento nuevo.</li>
 *   <li>igual y {@code activeIntentId} nulo: {@link Decision#LINK}; vincula su intent (vale para el primer intento:
 *       {@code activeAttempt} inicial 0 y {@code request.resolved} genera el intento 1).</li>
 *   <li>igual y mismo intent (p. ej. el que fijo el comando de reintento): {@link Decision#SAME}; se aplica.</li>
 *   <li>menor, o mismo numero con otro intent: {@link Decision#STALE}; no-op.</li>
 * </ul>
 */
public final class PaymentAdoption {

    public enum Decision {
        ADOPT, LINK, SAME, STALE;

        /** {@code true} si el evento debe aplicarse al intento activo. */
        public boolean applies() {
            return this != STALE;
        }
    }

    private PaymentAdoption() {
    }

    public static Decision decide(AppointmentRequest request, UUID intentId, int attemptNumber) {
        if (attemptNumber > request.activeAttempt()) {
            return Decision.ADOPT;
        }
        if (attemptNumber < request.activeAttempt()) {
            return Decision.STALE;
        }
        if (request.activeIntentId() == null) {
            return Decision.LINK;
        }
        return request.activeIntentId().equals(intentId) ? Decision.SAME : Decision.STALE;
    }
}
