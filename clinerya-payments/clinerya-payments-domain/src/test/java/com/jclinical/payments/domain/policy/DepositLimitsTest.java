package com.jclinical.payments.domain.policy;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DepositLimitsTest {

    @Test
    void keepsTheConfiguredLimits() {
        DepositLimits limits = new DepositLimits(5_000_000L, Duration.ofHours(1));

        assertEquals(5_000_000L, limits.maxChargeCents());
        assertEquals(Duration.ofHours(1), limits.maxQrTtl());
    }

    @Test
    void limitsMustBePositive() {
        assertThrows(IllegalArgumentException.class, () -> new DepositLimits(0L, Duration.ofHours(1)));
        assertThrows(IllegalArgumentException.class, () -> new DepositLimits(-1L, Duration.ofHours(1)));
        assertThrows(IllegalArgumentException.class, () -> new DepositLimits(100L, Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> new DepositLimits(100L, Duration.ofSeconds(-1)));
        assertThrows(NullPointerException.class, () -> new DepositLimits(100L, null));
    }
}
