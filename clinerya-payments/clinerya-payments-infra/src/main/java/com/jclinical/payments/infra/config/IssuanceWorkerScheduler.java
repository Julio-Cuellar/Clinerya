package com.jclinical.payments.infra.config;

import com.jclinical.payments.domain.issuance.async.AsyncIssuanceSettings;
import com.jclinical.payments.domain.issuance.async.IssuanceJobStore;
import com.jclinical.payments.domain.issuance.async.IssuanceMetricsPort;
import com.jclinical.payments.domain.issuance.async.IssuanceWorker;
import com.jclinical.payments.domain.issuance.async.LeasedJob;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Clock;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Reclama trabajos solo cuando hay capacidad y mantiene vivos los leases durante el preflight externo. */
@ConditionalOnProperty(prefix = "app.payments.codi.async-issuance.worker", name = "enabled", havingValue = "true", matchIfMissing = true)
public final class IssuanceWorkerScheduler implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(IssuanceWorkerScheduler.class);
    private final IssuanceJobStore jobs;
    private final WorkProcessor worker;
    private final AsyncIssuanceSettings settings;
    private final ThreadPoolExecutor executor;
    private final Clock clock;
    private final IssuanceMetricsPort metrics;
    private volatile boolean closing;
    private final String owner = "worker-" + UUID.randomUUID();
    private final ScheduledExecutorService heartbeats = Executors.newScheduledThreadPool(1, task -> {
        Thread thread = new Thread(task, "payments-codi-lease-heartbeat");
        thread.setDaemon(true);
        return thread;
    });

    public IssuanceWorkerScheduler(IssuanceJobStore jobs, IssuanceWorker worker, AsyncIssuanceSettings settings,
                                   ThreadPoolExecutor executor, IssuanceMetricsPort metrics, Clock clock) {
        this(jobs, new WorkProcessor() {
            public void process(LeasedJob lease) { worker.process(lease); }
            public int sweepExpiredBeforeStart(int limit) { return worker.sweepExpiredBeforeStart(limit); }
        }, settings, executor, metrics, clock);
    }

    IssuanceWorkerScheduler(IssuanceJobStore jobs, WorkProcessor worker, AsyncIssuanceSettings settings,
                            ThreadPoolExecutor executor, IssuanceMetricsPort metrics, Clock clock) {
        this.jobs = Objects.requireNonNull(jobs);
        this.worker = Objects.requireNonNull(worker);
        this.settings = Objects.requireNonNull(settings);
        this.executor = Objects.requireNonNull(executor);
        this.clock = Objects.requireNonNull(clock);
        this.metrics = Objects.requireNonNull(metrics);
    }

    @Scheduled(fixedDelayString = "${app.payments.codi.async-issuance.worker.interval-ms:250}",
            initialDelayString = "${app.payments.codi.async-issuance.worker.initial-delay-ms:1000}")
    public void run() {
        if (closing) return;
        try {
            int recovered = jobs.recoverExpiredLeases(clock.instant());
            if (recovered > 0) metrics.leasesRecovered(recovered);
            worker.sweepExpiredBeforeStart(100);
            while (executor.getActiveCount() + executor.getQueue().size() < settings.maxInFlightGlobal()) {
                var lease = jobs.claimNext(owner, clock.instant(), settings.lease(), settings.maxInFlightGlobal(),
                        settings.maxInFlightPerClinic());
                if (lease.isEmpty()) break;
                submit(lease.get());
            }
        } catch (RuntimeException failure) {
            log.error("No se pudo reclamar trabajo de emisión: {}", failure.getClass().getSimpleName());
        }
    }

    private void submit(LeasedJob lease) {
        long heartbeatEvery = Math.max(1000, settings.lease().toMillis() / 3);
        ScheduledFuture<?> heartbeat = heartbeats.scheduleAtFixedRate(() -> {
            try {
                jobs.heartbeat(lease.job().intentId(), lease.leaseOwner(), lease.leaseGeneration(),
                        clock.instant().plus(settings.lease()));
            } catch (RuntimeException failure) {
                log.warn("Heartbeat de emisión falló ({})", failure.getClass().getSimpleName());
            }
        }, heartbeatEvery, heartbeatEvery, TimeUnit.MILLISECONDS);
        try {
            executor.execute(() -> {
                try { worker.process(lease); }
                catch (RuntimeException failure) {
                    log.error("Worker de emisión terminó con error ({})", failure.getClass().getSimpleName());
                } finally { heartbeat.cancel(false); }
            });
        } catch (RuntimeException rejected) {
            heartbeat.cancel(false);
            log.warn("Worker de emisión sin capacidad disponible");
        }
    }

    interface WorkProcessor {
        void process(LeasedJob lease);
        int sweepExpiredBeforeStart(int limit);
    }

    @Override
    public void close() {
        closing = true;
        executor.shutdown();
        try {
            if (!executor.awaitTermination(settings.shutdownWait().toMillis(), TimeUnit.MILLISECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            executor.shutdownNow();
        } finally { heartbeats.shutdownNow(); }
    }
}
