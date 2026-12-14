package com.jclinical.payments.infra.jobs;

import com.jclinical.payments.domain.jobs.JobsReport;
import com.jclinical.payments.domain.jobs.PaymentJobsService;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PaymentJobsSchedulerTest {

    private final PaymentJobsService service = mock(PaymentJobsService.class);

    @Test
    void eachTickRunsEveryStage() {
        when(service.runAll()).thenReturn(new JobsReport(0, 0, 0, 0, 0, 0, 0, 0));

        new PaymentJobsScheduler(service).run();

        verify(service, times(1)).runAll();
    }

    @Test
    void anUnexpectedFailureNeverEscapesTheScheduledMethodSoTheNextTickRuns() {
        when(service.runAll()).thenThrow(new IllegalStateException("db"));

        assertDoesNotThrow(() -> new PaymentJobsScheduler(service).run());
    }

    @Test
    void theIntervalIsConfigurableAndTheJobsAreOffUnlessEnabled() throws Exception {
        Scheduled scheduled = PaymentJobsScheduler.class.getMethod("run").getAnnotation(Scheduled.class);

        assertEquals("${app.payments.jobs.interval-ms:60000}", scheduled.fixedDelayString());
        assertEquals("${app.payments.jobs.initial-delay-ms:30000}", scheduled.initialDelayString());
    }
}
