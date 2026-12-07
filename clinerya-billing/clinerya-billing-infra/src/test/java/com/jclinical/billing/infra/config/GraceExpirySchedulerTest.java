package com.jclinical.billing.infra.config;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import com.jclinical.billing.domain.stripe.GraceExpiryResult;
import com.jclinical.billing.domain.stripe.StripeBillingService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class GraceExpirySchedulerTest {

    private static final Instant NOW = Instant.parse("2026-12-14T12:00:00Z");

    private final StripeBillingService billing = mock(StripeBillingService.class);
    private final GraceExpiryScheduler scheduler =
            new GraceExpiryScheduler(billing, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void runExpiresGraceUsingTheCurrentInstant() {
        when(billing.expireGrace(NOW)).thenReturn(new GraceExpiryResult(2, 1));

        scheduler.run();

        verify(billing).expireGrace(NOW);
    }

    @Test
    void runSwallowsUnexpectedErrorsSoTheScheduleKeepsGoing() {
        when(billing.expireGrace(NOW)).thenThrow(new IllegalStateException("db down"));

        assertDoesNotThrow(scheduler::run);
    }

    @Test
    void publicConstructorUsesTheSystemClock() {
        when(billing.expireGrace(org.mockito.ArgumentMatchers.any())).thenReturn(new GraceExpiryResult(0, 0));

        assertDoesNotThrow(() -> new GraceExpiryScheduler(billing).run());
    }
}
