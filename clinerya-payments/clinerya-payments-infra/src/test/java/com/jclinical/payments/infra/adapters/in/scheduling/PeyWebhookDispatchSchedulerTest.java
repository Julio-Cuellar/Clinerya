package com.jclinical.payments.infra.adapters.in.scheduling;

import com.jclinical.payments.domain.webhook.DispatchReport;
import com.jclinical.payments.domain.webhook.WebhookProcessingService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PeyWebhookDispatchSchedulerTest {

    private final WebhookProcessingService service = mock(WebhookProcessingService.class);

    @Test
    void eachCycleProcessesOneBatch() {
        when(service.processPending(25)).thenReturn(new DispatchReport(0, 0, 0, 0, 0, 0, 0));

        new PeyWebhookDispatchScheduler(service, 25).dispatch();

        verify(service).processPending(25);
    }

    @Test
    void anUnexpectedFailureDoesNotKillTheSchedule() {
        when(service.processPending(5)).thenThrow(new IllegalStateException("base no disponible"));

        assertDoesNotThrow(() -> new PeyWebhookDispatchScheduler(service, 5).dispatch());
    }

    @Test
    void aBatchSmallerThanOneIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new PeyWebhookDispatchScheduler(service, 0));
    }
}
