package com.jclinical.payments.infra.config;

import com.jclinical.payments.domain.issuance.async.*;
import com.jclinical.payments.domain.issuance.IssuanceKind;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class IssuanceWorkerSchedulerTest {
    private static final Instant NOW = Instant.parse("2026-12-13T12:00:00Z");

    @Test
    void runSweepsRecoversCountsAndShutdownWaitsForSlowWorker() throws Exception {
        FakeJobs jobs = new FakeJobs();
        jobs.recovered = 2;
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger sweeps = new AtomicInteger();
        AtomicInteger recoveredMetric = new AtomicInteger();
        IssuanceMetricsPort metrics = new IssuanceMetricsPort() {
            public void leasesRecovered(int count) { recoveredMetric.addAndGet(count); }
        };
        var pool = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(1));
        var settings = new AsyncIssuanceSettings(1, 1, 10, 2, Duration.ofSeconds(6), Duration.ofMinutes(2),
                Duration.ofMinutes(2), Duration.ofSeconds(2));
        var scheduler = new IssuanceWorkerScheduler(jobs, new IssuanceWorkerScheduler.WorkProcessor() {
            public void process(LeasedJob lease) { entered.countDown(); try { release.await(); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); } }
            public int sweepExpiredBeforeStart(int limit) { sweeps.incrementAndGet(); return 1; }
        }, settings, pool, metrics, Clock.fixed(NOW, ZoneOffset.UTC));

        scheduler.run();
        assertTrue(entered.await(2, TimeUnit.SECONDS));
        assertEquals(1, sweeps.get());
        assertEquals(2, recoveredMetric.get());
        assertEquals(1, jobs.claims);
        Thread closing = new Thread(scheduler::close);
        closing.start();
        Thread.sleep(100);
        assertTrue(closing.isAlive(), "close debe esperar dentro de shutdown-wait");
        release.countDown();
        closing.join(2_000);
        assertFalse(closing.isAlive());
        scheduler.run();
        assertEquals(1, jobs.claims, "no debe reclamar después del cierre");
        assertTrue(pool.isShutdown());
    }

    @Test
    void runContainsStoreFailureAndRejectedExecutorSubmission() {
        FakeJobs brokenJobs = new FakeJobs();
        brokenJobs.failRecovery = true;
        var pool = pool();
        var settings = settings();
        var broken = new IssuanceWorkerScheduler(brokenJobs, noOpProcessor(), settings, pool,
                IssuanceMetricsPort.NOOP, Clock.fixed(NOW, ZoneOffset.UTC));
        assertDoesNotThrow(broken::run);
        broken.close();

        FakeJobs jobs = new FakeJobs();
        var stoppedPool = pool();
        stoppedPool.shutdown();
        var rejected = new IssuanceWorkerScheduler(jobs, noOpProcessor(), settings, stoppedPool,
                IssuanceMetricsPort.NOOP, Clock.fixed(NOW, ZoneOffset.UTC));
        assertDoesNotThrow(rejected::run);
        assertEquals(2, jobs.claims);
        rejected.close();
    }

    private static IssuanceWorkerScheduler.WorkProcessor noOpProcessor() {
        return new IssuanceWorkerScheduler.WorkProcessor() {
            public void process(LeasedJob lease) { }
            public int sweepExpiredBeforeStart(int limit) { return 0; }
        };
    }

    private static ThreadPoolExecutor pool() {
        return new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(1));
    }

    private static AsyncIssuanceSettings settings() {
        return new AsyncIssuanceSettings(1, 1, 10, 2, Duration.ofSeconds(6), Duration.ofMinutes(2),
                Duration.ofMinutes(2), Duration.ofSeconds(1));
    }

    private static final class FakeJobs implements IssuanceJobStore {
        int claims;
        int recovered;
        boolean failRecovery;
        public InsertJobResult insertIfCapacity(IssuanceJob job, int global, int clinic) { throw new AssertionError(); }
        public Optional<IssuanceJob> find(UUID id) { return Optional.empty(); }
        public Optional<IssuanceJobState> stateOf(UUID id) { return Optional.empty(); }
        public Optional<LeasedJob> claimNext(String owner, Instant now, Duration lease, int global, int clinic) {
            return claims++ == 0 ? Optional.of(new LeasedJob(job(), owner, 1, now.plus(lease))) : Optional.empty();
        }
        public boolean heartbeat(UUID id, String owner, long generation, Instant until) { return true; }
        public boolean markCallStarted(UUID id, String owner, long generation, Instant started, Instant now) { return false; }
        public boolean recordBounds(UUID id, String owner, long generation, Instant hold, Instant qr) { return false; }
        public boolean releaseToReady(UUID id, String owner, long generation, Instant at, String code) { return false; }
        public boolean complete(UUID id, String owner, long generation) { return false; }
        public boolean markNeedsReview(UUID id, String code) { return false; }
        public boolean closeOrphan(UUID id, Instant now) { return false; }
        public int recoverExpiredLeases(Instant now) { if (failRecovery) throw new IllegalStateException("test"); return recovered; }
        public List<UUID> findExpiredBeforeStart(Instant now, int limit) { return List.of(); }
        public boolean closeExpiredBeforeStart(UUID id, Instant now) { return false; }
        public JobQueueStats stats(Instant now) { return new JobQueueStats(0, 0, Duration.ZERO); }
        private static IssuanceJob job() {
            UUID id = UUID.randomUUID();
            return new IssuanceJob(id, IssuanceKind.REQUEST_RESOLVED, id, id, id, id, id, 1, 100,
                    NOW.plusSeconds(600), NOW.plusSeconds(480), "QR", 1, "a".repeat(64), "test-kid", NOW);
        }
    }
}
