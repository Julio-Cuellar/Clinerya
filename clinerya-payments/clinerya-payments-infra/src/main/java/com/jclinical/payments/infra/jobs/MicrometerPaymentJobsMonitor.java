package com.jclinical.payments.infra.jobs;

import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.jobs.JobAlert;
import com.jclinical.payments.domain.jobs.JobMetric;
import com.jclinical.payments.domain.jobs.PaymentJobsMonitor;
import com.jclinical.payments.domain.jobs.StatusStat;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Metricas Micrometer de B12. Etiquetas de cardinalidad baja y fija ({@code status}, {@code metric}); nunca ids de
 * cobro, de intent ni de solicitud.
 * <ul>
 *   <li>{@code payments.intents{status}}: intents por estado (unidad: intents).</li>
 *   <li>{@code payments.intents.oldest.age.seconds{status}}: antiguedad del mas antiguo del estado, en segundos
 *       (0 si no hay ninguno).</li>
 *   <li>{@code payments.jobs{metric}}: contador acumulado de transiciones y eventos de los jobs.</li>
 * </ul>
 * Los gauges se registran de una vez para todos los estados y los actualiza cada pasada de los jobs: leerlos no toca la
 * base. Las alertas las emite {@link LoggingPaymentJobsMonitor}.
 */
public class MicrometerPaymentJobsMonitor implements PaymentJobsMonitor {

    private final MeterRegistry registry;
    private final Map<PaymentIntentStatus, AtomicLong> counts = new EnumMap<>(PaymentIntentStatus.class);
    private final Map<PaymentIntentStatus, AtomicLong> ages = new EnumMap<>(PaymentIntentStatus.class);

    public MicrometerPaymentJobsMonitor(MeterRegistry registry) {
        this.registry = registry;
        for (PaymentIntentStatus status : PaymentIntentStatus.values()) {
            AtomicLong count = new AtomicLong();
            AtomicLong age = new AtomicLong();
            counts.put(status, count);
            ages.put(status, age);
            Gauge.builder("payments.intents", count, AtomicLong::get).tag("status", status.name())
                    .description("Intents de cobro por estado").register(registry);
            Gauge.builder("payments.intents.oldest.age.seconds", age, AtomicLong::get).tag("status", status.name())
                    .baseUnit("seconds").description("Antiguedad del intent mas antiguo del estado").register(registry);
        }
    }

    @Override
    public void count(JobMetric metric, long amount) {
        registry.counter("payments.jobs", "metric", metric.name().toLowerCase(Locale.ROOT)).increment(amount);
    }

    @Override
    public void snapshot(Map<PaymentIntentStatus, StatusStat> stats, Instant now) {
        for (PaymentIntentStatus status : PaymentIntentStatus.values()) {
            StatusStat stat = stats.get(status);
            counts.get(status).set(stat == null ? 0 : stat.count());
            ages.get(status).set(stat == null || stat.oldestUpdatedAt() == null ? 0
                    : Math.max(0, Duration.between(stat.oldestUpdatedAt(), now).toSeconds()));
        }
    }

    /** Las alertas no son metricas: las emite el monitor de log. */
    @Override
    public void alert(JobAlert alert, long inStatus, Duration oldestAge) {
        // intencionalmente vacio
    }
}
