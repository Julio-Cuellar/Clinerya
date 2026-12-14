package com.jclinical.payments.infra.adapters.in.messaging;

import com.jclinical.payments.domain.issuance.async.AsyncIssuanceSettings;
import com.jclinical.payments.domain.issuance.async.IssuanceJobStore;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Clock;
import java.util.concurrent.atomic.AtomicBoolean;

/** Pausa intake cuando hay saturación y reanuda al liberar el cupo durable. */
public final class IntakeGate {
    private final RabbitListenerEndpointRegistry registry;
    private final IssuanceJobStore jobs;
    private final AsyncIssuanceSettings settings;
    private final Clock clock;
    private final AtomicBoolean paused = new AtomicBoolean();

    public IntakeGate(RabbitListenerEndpointRegistry registry, IssuanceJobStore jobs,
                      AsyncIssuanceSettings settings, Clock clock) {
        this.registry = registry;
        this.jobs = jobs;
        this.settings = settings;
        this.clock = clock;
    }

    public void pause() {
        if (!paused.compareAndSet(false, true)) return;
        stop("paymentsAsyncRequestResolved");
        stop("paymentsAsyncRetryRequested");
    }

    @Scheduled(fixedDelayString = "${app.payments.codi.async-issuance.intake-resume-check-ms:5000}")
    public void resumeWhenCapacityReturns() {
        if (!paused.get()) return;
        IssuanceJobStore.JobQueueStats stats = jobs.stats(clock.instant());
        if (stats.ready() + stats.inFlight() >= settings.queueCapGlobal()) return;
        start("paymentsAsyncRequestResolved");
        start("paymentsAsyncRetryRequested");
        paused.set(false);
    }

    private void stop(String id) {
        var container = registry.getListenerContainer(id);
        if (container != null && container.isRunning()) container.stop();
    }

    private void start(String id) {
        var container = registry.getListenerContainer(id);
        if (container != null && !container.isRunning()) container.start();
    }
}
