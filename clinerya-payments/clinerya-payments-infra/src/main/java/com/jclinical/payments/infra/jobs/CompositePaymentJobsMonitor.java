package com.jclinical.payments.infra.jobs;

import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.jobs.JobAlert;
import com.jclinical.payments.domain.jobs.JobMetric;
import com.jclinical.payments.domain.jobs.PaymentJobsMonitor;
import com.jclinical.payments.domain.jobs.StatusStat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Reenvia cada llamada a todos los monitores (metricas y alertas). */
public class CompositePaymentJobsMonitor implements PaymentJobsMonitor {

    private final List<PaymentJobsMonitor> delegates;

    public CompositePaymentJobsMonitor(PaymentJobsMonitor... delegates) {
        this.delegates = List.of(delegates);
    }

    @Override
    public void count(JobMetric metric, long amount) {
        delegates.forEach(d -> d.count(metric, amount));
    }

    @Override
    public void snapshot(Map<PaymentIntentStatus, StatusStat> stats, Instant now) {
        delegates.forEach(d -> d.snapshot(stats, now));
    }

    @Override
    public void alert(JobAlert alert, long inStatus, Duration oldestAge) {
        delegates.forEach(d -> d.alert(alert, inStatus, oldestAge));
    }
}
