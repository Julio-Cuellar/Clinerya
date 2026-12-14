package com.jclinical.automation.domain.service;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * O-I: ventana_de_pago es un piso configurable (30 min inicial) que debe ser mayor que el margen del barrido
 * mas el presupuesto de emision N; si no, un anticipo aceptado podria barrerse antes de poder emitirse.
 */
class PaymentWindowPolicyTest {

    @Test
    void theDefaultsAreValidAndUseAThirtyMinuteWindow() {
        PaymentWindowPolicy policy = PaymentWindowPolicy.defaults();

        assertEquals(Duration.ofMinutes(30), policy.paymentWindow());
        assertEquals(Duration.ofMinutes(3), policy.sweepMargin());
    }

    @Test
    void theWindowMustExceedTheSweepMarginPlusTheIssueBudget() {
        assertEquals(Duration.ofMinutes(5),
                new PaymentWindowPolicy(Duration.ofMinutes(5), Duration.ofMinutes(3), Duration.ofMinutes(1)).paymentWindow());
        assertThrows(IllegalArgumentException.class,
                () -> new PaymentWindowPolicy(Duration.ofMinutes(4), Duration.ofMinutes(3), Duration.ofMinutes(1)));
        assertThrows(IllegalArgumentException.class,
                () -> new PaymentWindowPolicy(Duration.ofMinutes(2), Duration.ofMinutes(3), Duration.ofMinutes(1)));
    }

    @Test
    void durationsMustBePositive() {
        assertThrows(IllegalArgumentException.class,
                () -> new PaymentWindowPolicy(Duration.ZERO, Duration.ofMinutes(3), Duration.ofMinutes(1)));
        assertThrows(IllegalArgumentException.class,
                () -> new PaymentWindowPolicy(Duration.ofMinutes(30), Duration.ZERO, Duration.ofMinutes(1)));
        assertThrows(IllegalArgumentException.class,
                () -> new PaymentWindowPolicy(Duration.ofMinutes(30), Duration.ofMinutes(3), Duration.ofSeconds(-1)));
        assertThrows(NullPointerException.class,
                () -> new PaymentWindowPolicy(null, Duration.ofMinutes(3), Duration.ofMinutes(1)));
    }
}
