package com.jclinical.payments.infra.jobs;

import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.jobs.JobAlert;
import com.jclinical.payments.domain.jobs.JobMetric;
import com.jclinical.payments.domain.jobs.PaymentJobsMonitor;
import com.jclinical.payments.domain.jobs.StatusStat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;

/**
 * Alertas de B12 como lineas estructuradas {@code ALERT name=… key=value} a nivel ERROR bajo el logger
 * {@value #LOGGER_NAME} (el mismo estilo que {@code clinerya-messaging}): es lo que vigila el monitoreo, porque Prometheus
 * y Alertmanager quedan fuera del MVP (D6). Solo lleva conteos y antiguedades: nunca ids de cobro ni datos personales.
 */
public class LoggingPaymentJobsMonitor implements PaymentJobsMonitor {

    /** Logger dedicado para que el monitoreo filtre por el. */
    public static final String LOGGER_NAME = "com.jclinical.payments.alerts";

    private static final Logger ALERT_LOG = LoggerFactory.getLogger(LOGGER_NAME);
    private static final Logger LOG = LoggerFactory.getLogger(LoggingPaymentJobsMonitor.class);

    @Override
    public void count(JobMetric metric, long amount) {
        if (amount > 0) {
            LOG.debug("Jobs de pagos: {} +{}", metric, amount);
        }
    }

    @Override
    public void snapshot(Map<PaymentIntentStatus, StatusStat> stats, Instant now) {
        LOG.debug("Jobs de pagos: intents por estado {}", stats.entrySet().stream()
                .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, e -> e.getValue().count())));
    }

    @Override
    public void alert(JobAlert alert, long inStatus, Duration oldestAge) {
        ALERT_LOG.error("ALERT name=payment_{} count={} oldestAgeSeconds={}",
                alert.name().toLowerCase(Locale.ROOT), inStatus, oldestAge.toSeconds());
    }
}
