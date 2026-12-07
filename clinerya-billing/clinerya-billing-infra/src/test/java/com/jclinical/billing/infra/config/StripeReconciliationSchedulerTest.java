package com.jclinical.billing.infra.config;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.jclinical.billing.domain.stripe.ReconcileResult;
import com.jclinical.billing.domain.stripe.StripeReconciliationService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class StripeReconciliationSchedulerTest {

    private static final Instant NOW = Instant.parse("2026-12-08T03:00:00Z");

    private final StripeReconciliationService reconciliation = mock(StripeReconciliationService.class);
    private final StripeReconciliationScheduler scheduler =
            new StripeReconciliationScheduler(reconciliation, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void runReconcilesUsingTheCurrentInstant() {
        when(reconciliation.reconcile(NOW)).thenReturn(new ReconcileResult(3, 1, 1));

        scheduler.run();

        verify(reconciliation).reconcile(NOW);
    }

    @Test
    void runSwallowsUnexpectedErrorsSoTheScheduleKeepsGoing() {
        when(reconciliation.reconcile(NOW)).thenThrow(new IllegalStateException("stripe down"));

        assertDoesNotThrow(scheduler::run);
    }

    @Test
    void publicConstructorUsesTheSystemClock() {
        when(reconciliation.reconcile(any())).thenReturn(new ReconcileResult(0, 0, 0));

        assertDoesNotThrow(() -> new StripeReconciliationScheduler(reconciliation).run());
    }
}
