package com.jclinical.automation.domain.service;

import java.time.Duration;
import java.util.Objects;

/**
 * Tiempos del anticipo (I12, O-I). {@code paymentWindow} es la ventana de pago: un piso al que se renueva el
 * apartado al pasar a AWAITING_PAYMENT (E13 conserva uno mas largo) y el TTL del apartado de un reintento
 * (valor inicial 30 min). {@code sweepMargin} es {@code M_barrido} (propiedad compartida de la aplicacion;
 * incluye PRE_QR, N de B12 y T_entrega, valor inicial 3 min) e {@code issueBudget} es N, el presupuesto de
 * emision. Validacion de configuracion: {@code paymentWindow > sweepMargin + issueBudget}; si no, un anticipo
 * aceptado podria barrerse antes de poder emitirse.
 */
public record PaymentWindowPolicy(Duration paymentWindow, Duration sweepMargin, Duration issueBudget) {

    public PaymentWindowPolicy {
        Objects.requireNonNull(paymentWindow, "paymentWindow");
        Objects.requireNonNull(sweepMargin, "sweepMargin");
        Objects.requireNonNull(issueBudget, "issueBudget");
        requirePositive(paymentWindow, "ventana de pago");
        requirePositive(sweepMargin, "margen de barrido");
        requirePositive(issueBudget, "presupuesto de emision");
        if (paymentWindow.compareTo(sweepMargin.plus(issueBudget)) <= 0) {
            throw new IllegalArgumentException(
                    "La ventana de pago debe ser mayor que el margen de barrido mas el presupuesto de emision.");
        }
    }

    public static PaymentWindowPolicy defaults() {
        return new PaymentWindowPolicy(Duration.ofMinutes(30), Duration.ofMinutes(3), Duration.ofMinutes(1));
    }

    private static void requirePositive(Duration value, String name) {
        if (value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException("La " + name + " debe ser positiva.");
        }
    }
}
