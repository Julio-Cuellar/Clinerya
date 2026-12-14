package com.jclinical.payments.domain.digital;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DigitalPaymentActionPolicyTest {
    private static final Instant NOW = Instant.parse("2026-12-13T12:00:00Z");
    private final DigitalPaymentActionPolicy policy = new DigitalPaymentActionPolicy(3, 2);

    @Test
    void allowsOnlyIssuedUnpaidQrWithMoreThanTwoMinutesAndRemainingLimit() {
        assertEquals(null, policy.reason(facts("ISSUED", NOW.plusSeconds(121), false), NOW, 2,
                NOW.minusSeconds(121), true, 10_000L, 10_000L));
    }

    @Test
    void rejectsNonIssuedExpiringPaidUnauthorizedAndAmountMismatch() {
        assertEquals("INTENT_NOT_ISSUED", policy.reason(facts("UNKNOWN", NOW.plusSeconds(900), false), NOW, 0, null, true, 1L, 1L));
        assertEquals("QR_EXPIRING", policy.reason(facts("ISSUED", NOW.plusSeconds(120), false), NOW, 0, null, true, 1L, 1L));
        assertEquals("ALREADY_PAID", policy.reason(facts("ISSUED", NOW.plusSeconds(900), true), NOW, 0, null, true, 1L, 1L));
        assertEquals("NO_PERMISSION", policy.reason(facts("ISSUED", NOW.plusSeconds(900), false), NOW, 0, null, false, 1L, 1L));
        assertEquals("AMOUNT_MISMATCH", policy.reason(facts("ISSUED", NOW.plusSeconds(900), false), NOW, 0, null, true, 2L, 1L));
    }

    @Test
    void limitsThreePerHourAndRequiresTwoMinutesSincePreviousAction() {
        assertEquals("RESEND_RATE_LIMITED", policy.reason(facts("ISSUED", NOW.plusSeconds(900), false), NOW, 3, null, true, 1L, 1L));
        assertEquals("RESEND_RATE_LIMITED", policy.reason(facts("ISSUED", NOW.plusSeconds(900), false), NOW, 0,
                NOW.minusSeconds(119), true, 1L, 1L));
        assertEquals(3600, policy.retryAfterSeconds(NOW, 3, NOW.minusSeconds(119)));
        assertEquals(1, policy.retryAfterSeconds(NOW, 0, NOW.minusSeconds(119)));
    }

    private static ResendFactsPort.ResendFacts facts(String status, Instant expires, boolean paid) {
        return new ResendFactsPort.ResendFacts(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), status, 10_000L, expires, paid);
    }
}
