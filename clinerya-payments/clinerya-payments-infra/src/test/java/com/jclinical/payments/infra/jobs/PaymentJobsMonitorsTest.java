package com.jclinical.payments.infra.jobs;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.jobs.JobAlert;
import com.jclinical.payments.domain.jobs.JobMetric;
import com.jclinical.payments.domain.jobs.StatusStat;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** B12: metricas Micrometer (intents por estado, antiguedades, contadores) y alertas estructuradas, sin PII. */
class PaymentJobsMonitorsTest {

    private static final Instant NOW = Instant.parse("2026-12-14T15:00:00Z");

    private final MeterRegistry registry = new SimpleMeterRegistry();
    private final Logger logger = (Logger) LoggerFactory.getLogger(LoggingPaymentJobsMonitor.LOGGER_NAME);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    @BeforeEach
    void attach() {
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void detach() {
        logger.detachAppender(appender);
    }

    private double gauge(String name, String status) {
        return registry.get(name).tag("status", status).gauge().value();
    }

    @Test
    void theSnapshotPublishesCountPerStatusAndTheOldestAgeInSeconds() {
        MicrometerPaymentJobsMonitor monitor = new MicrometerPaymentJobsMonitor(registry);

        monitor.snapshot(Map.of(
                PaymentIntentStatus.UNKNOWN, new StatusStat(3, NOW.minusSeconds(600)),
                PaymentIntentStatus.RISK_PENDING, new StatusStat(1, NOW.minusSeconds(45))), NOW);

        assertEquals(3, gauge("payments.intents", "UNKNOWN"));
        assertEquals(1, gauge("payments.intents", "RISK_PENDING"));
        assertEquals(600, gauge("payments.intents.oldest.age.seconds", "UNKNOWN"));
        assertEquals(45, gauge("payments.intents.oldest.age.seconds", "RISK_PENDING"));
        assertEquals(0, gauge("payments.intents.oldest.age.seconds", "ISSUING"));
        assertEquals(0, gauge("payments.intents", "ISSUING"));
    }

    @Test
    void aStatusThatEmptiedGoesBackToZeroInsteadOfKeepingTheLastValue() {
        MicrometerPaymentJobsMonitor monitor = new MicrometerPaymentJobsMonitor(registry);
        monitor.snapshot(Map.of(PaymentIntentStatus.UNKNOWN, new StatusStat(2, NOW.minusSeconds(60))), NOW);

        monitor.snapshot(Map.of(), NOW);

        assertEquals(0, gauge("payments.intents", "UNKNOWN"));
        assertEquals(0, gauge("payments.intents.oldest.age.seconds", "UNKNOWN"));
    }

    @Test
    void countersAccumulateByMetricWithALowCardinalityTagAndNothingElse() {
        MicrometerPaymentJobsMonitor monitor = new MicrometerPaymentJobsMonitor(registry);

        monitor.count(JobMetric.ISSUED_EXPIRED, 2);
        monitor.count(JobMetric.ISSUED_EXPIRED, 1);
        monitor.count(JobMetric.CASES_CREATED, 4);

        assertEquals(3.0, registry.get("payments.jobs").tag("metric", "issued_expired").counter().count());
        assertEquals(4.0, registry.get("payments.jobs").tag("metric", "cases_created").counter().count());
        registry.getMeters().forEach(meter -> meter.getId().getTags().forEach(tag ->
                assertTrue(tag.getKey().equals("status") || tag.getKey().equals("metric"), tag.getKey())));
    }

    @Test
    void anAlertIsAStructuredErrorLineWithOnlyCountsAndAges() {
        new LoggingPaymentJobsMonitor().alert(JobAlert.UNKNOWN_STUCK, 4, Duration.ofSeconds(1810));

        assertEquals(1, appender.list.size());
        ILoggingEvent line = appender.list.get(0);
        assertEquals(Level.ERROR, line.getLevel());
        assertEquals("ALERT name=payment_unknown_stuck count=4 oldestAgeSeconds=1810", line.getFormattedMessage());
    }

    @Test
    void theLoggingMonitorDoesNotLogCountersOrSnapshotsAtErrorLevel() {
        LoggingPaymentJobsMonitor monitor = new LoggingPaymentJobsMonitor();

        monitor.count(JobMetric.STAGE_FAILED, 1);
        monitor.snapshot(Map.of(PaymentIntentStatus.UNKNOWN, new StatusStat(1, NOW)), NOW);

        assertTrue(appender.list.stream().noneMatch(e -> e.getLevel().isGreaterOrEqual(Level.ERROR)));
    }

    @Test
    void theCompositeForwardsEverythingToBothMonitors() {
        MicrometerPaymentJobsMonitor micrometer = new MicrometerPaymentJobsMonitor(registry);
        CompositePaymentJobsMonitor composite = new CompositePaymentJobsMonitor(micrometer, new LoggingPaymentJobsMonitor());

        composite.count(JobMetric.CLOSED, 1);
        composite.snapshot(Map.of(PaymentIntentStatus.ISSUING, new StatusStat(1, NOW.minusSeconds(10))), NOW);
        composite.alert(JobAlert.ISSUING_STUCK, 1, Duration.ofSeconds(500));

        assertEquals(1.0, registry.get("payments.jobs").tag("metric", "closed").counter().count());
        assertEquals(1, gauge("payments.intents", "ISSUING"));
        assertEquals(1, appender.list.size());
        assertNotNull(appender.list.get(0));
        assertNull(registry.find("payments.jobs").tag("metric", "never").counter());
    }
}
