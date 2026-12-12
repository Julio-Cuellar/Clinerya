package com.jclinical.payments.domain.policy;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DepositPolicyTest {

    private static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final Duration TTL = Duration.ofMinutes(30);

    @Test
    void aFixedPolicyCarriesCentsAndNoPercentage() {
        DepositPolicy policy = DepositPolicy.fixed(CLINIC, true, 15_000L, TTL);

        assertEquals(DepositMode.FIXED, policy.mode());
        assertEquals(15_000L, policy.fixedAmountCents());
        assertNull(policy.percentBasisPoints());
        assertTrue(policy.enabled());
        assertEquals(TTL, policy.qrTtl());
    }

    @Test
    void aPercentPolicyCarriesBasisPointsAndNoFixedAmount() {
        DepositPolicy policy = DepositPolicy.percent(CLINIC, false, 2_500, TTL);

        assertEquals(DepositMode.PERCENT, policy.mode());
        assertEquals(2_500, policy.percentBasisPoints());
        assertNull(policy.fixedAmountCents());
        assertFalse(policy.enabled());
    }

    @Test
    void fixedAmountMustBePositive() {
        assertThrows(IllegalArgumentException.class, () -> DepositPolicy.fixed(CLINIC, true, 0L, TTL));
        assertThrows(IllegalArgumentException.class, () -> DepositPolicy.fixed(CLINIC, true, -1L, TTL));
        DepositPolicy.fixed(CLINIC, true, 1L, TTL);
    }

    @Test
    void basisPointsMustBeBetween1And10000() {
        assertThrows(IllegalArgumentException.class, () -> DepositPolicy.percent(CLINIC, true, 0, TTL));
        assertThrows(IllegalArgumentException.class, () -> DepositPolicy.percent(CLINIC, true, 10_001, TTL));
        DepositPolicy.percent(CLINIC, true, 1, TTL);
        DepositPolicy.percent(CLINIC, true, 10_000, TTL);
    }

    @Test
    void qrTtlMustBePositiveAndInWholeSeconds() {
        assertThrows(IllegalArgumentException.class, () -> DepositPolicy.fixed(CLINIC, true, 100L, Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> DepositPolicy.fixed(CLINIC, true, 100L, Duration.ofSeconds(-5)));
        assertThrows(IllegalArgumentException.class, () -> DepositPolicy.fixed(CLINIC, true, 100L, Duration.ofMillis(1500)));
        assertEquals(1L, DepositPolicy.fixed(CLINIC, true, 100L, Duration.ofSeconds(1)).qrTtl().toSeconds());
    }

    @Test
    void nullsAreRejected() {
        assertThrows(NullPointerException.class, () -> DepositPolicy.fixed(null, true, 100L, TTL));
        assertThrows(NullPointerException.class, () -> DepositPolicy.fixed(CLINIC, true, 100L, null));
        assertThrows(NullPointerException.class, () -> DepositPolicy.fixed(CLINIC, true, null, TTL));
    }

    @Test
    void mixedModesAreRejectedByTheCanonicalConstructor() {
        assertThrows(IllegalArgumentException.class,
                () -> new DepositPolicy(CLINIC, true, DepositMode.FIXED, 100L, 500, TTL));
        assertThrows(IllegalArgumentException.class,
                () -> new DepositPolicy(CLINIC, true, DepositMode.PERCENT, 100L, 500, TTL));
        assertThrows(IllegalArgumentException.class,
                () -> new DepositPolicy(CLINIC, true, DepositMode.FIXED, null, null, TTL));
        assertThrows(IllegalArgumentException.class,
                () -> new DepositPolicy(CLINIC, true, DepositMode.PERCENT, null, null, TTL));
    }
}
