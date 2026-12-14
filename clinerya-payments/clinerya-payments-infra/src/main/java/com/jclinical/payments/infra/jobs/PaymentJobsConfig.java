package com.jclinical.payments.infra.jobs;

import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.payments.domain.jobs.FormalCases;
import com.jclinical.payments.domain.jobs.JobsSettings;
import com.jclinical.payments.domain.jobs.PaymentJobEvents;
import com.jclinical.payments.domain.jobs.PaymentJobsMonitor;
import com.jclinical.payments.domain.jobs.PaymentJobsService;
import com.jclinical.payments.domain.jobs.PaymentJobsStore;
import com.jclinical.payments.domain.pey.PeyClientProvider;
import com.jclinical.payments.domain.review.ReviewCaseService;
import com.jclinical.payments.domain.tx.Atomic;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.format.DateTimeParseException;

/**
 * Ensambla B12 (jobs de expiracion y conciliacion). APAGADO por defecto: todo existe solo con
 * {@code app.payments.jobs.enabled=true}; al encenderlo hace falta un {@link PeyClientProvider} y se
 * consulta a Pey con las credenciales de cada clínica mediante {@code getCharge}.
 *
 * <p>Propiedades ({@code app.payments.jobs.*}, duraciones ISO-8601): {@code interval-ms} (60 000), {@code initial-delay-ms}
 * (30 000), {@code batch-size} (50), {@code lookup-batch-size} (20), {@code orphan-after} (PT3M),
 * {@code risk-pending.alert-after} (PT5M, D-7), {@code risk-pending.timeout-after} (PT15M), {@code expiry-grace}
 * (PT120S, I12), {@code close-after} (PT5M), {@code close-give-up-after} (PT24H), {@code unknown.alert-after} (PT10M),
 * {@code unknown.review-after} (PT1H) y los tipos de evento de la bandeja para pagos recuperados
 * ({@code reconcile.event-type-qr}, {@code reconcile.event-type-push}).
 *
 * <p><b>Validaciones de arranque:</b> {@code orphan-after} debe superar el timeout total de {@code PeyClient}
 * ({@code app.payments.pey.total-timeout-ms}) mas el presupuesto de {@code renewHold} ({@value #RENEW_HOLD_BUDGET_SECONDS}
 * s) mas un margen ({@value #ORPHAN_MARGIN_SECONDS} s) (F-05); {@code unknown.review-after} no puede ser menor que la
 * vigencia maxima de un QR ({@code app.payments.pey.max-qr-ttl-seconds}), porque antes de eso el cobro aun podria pagarse.
 */
@Configuration
@ConditionalOnProperty(prefix = "app.payments.jobs", name = "enabled", havingValue = "true")
public class PaymentJobsConfig {

    /** Presupuesto de la llamada a Agenda ({@code renewHold}): transaccion corta local. */
    static final long RENEW_HOLD_BUDGET_SECONDS = 10;
    /** Margen de seguridad sobre las dos llamadas. */
    static final long ORPHAN_MARGIN_SECONDS = 30;

    @Bean
    public PaymentJobsStore paymentJobsStore(JdbcTemplate jdbc) {
        return new JdbcPaymentJobsStore(jdbc);
    }

    @Bean
    public PaymentJobEvents paymentJobEvents(DomainEventPublisherPort publisher) {
        return new OutboxPaymentJobEvents(publisher, Clock.systemUTC());
    }

    @Bean
    public JobsSettings jobsSettings(
            @Value("${app.payments.jobs.orphan-after:PT3M}") String orphanAfter,
            @Value("${app.payments.jobs.risk-pending.alert-after:PT5M}") String fraudAlertAfter,
            @Value("${app.payments.jobs.risk-pending.timeout-after:PT15M}") String fraudTimeoutAfter,
            @Value("${app.payments.jobs.expiry-grace:PT120S}") String expiryGrace,
            @Value("${app.payments.jobs.close-after:PT5M}") String closeAfter,
            @Value("${app.payments.jobs.close-give-up-after:PT24H}") String closeGiveUpAfter,
            @Value("${app.payments.jobs.unknown.alert-after:PT10M}") String unknownAlertAfter,
            @Value("${app.payments.jobs.unknown.review-after:PT1H}") String unknownReviewAfter,
            @Value("${app.payments.jobs.batch-size:50}") int batchSize,
            @Value("${app.payments.jobs.lookup-batch-size:20}") int lookupBatchSize,
            @Value("${app.payments.jobs.reconcile.event-type-qr:codi.qr.payment_received}") String qrEventType,
            @Value("${app.payments.jobs.reconcile.event-type-push:codi.pn.payment_received}") String pushEventType,
            @Value("${app.payments.pey.total-timeout-ms:60000}") long peyTotalTimeoutMs,
            @Value("${app.payments.pey.max-qr-ttl-seconds:3600}") long maxQrTtlSeconds) {
        Duration orphan = parse(orphanAfter, "orphan-after");
        Duration minimumOrphan = Duration.ofMillis(peyTotalTimeoutMs).plusSeconds(RENEW_HOLD_BUDGET_SECONDS)
                .plusSeconds(ORPHAN_MARGIN_SECONDS);
        if (orphan.compareTo(minimumOrphan) <= 0) {
            throw new IllegalArgumentException("app.payments.jobs.orphan-after debe superar el timeout de PeyClient mas "
                    + "renewHold mas un margen (" + minimumOrphan + ")");
        }
        Duration review = parse(unknownReviewAfter, "unknown.review-after");
        if (review.compareTo(Duration.ofSeconds(maxQrTtlSeconds)) < 0) {
            throw new IllegalArgumentException("app.payments.jobs.unknown.review-after no puede ser menor que la vigencia "
                    + "maxima de un QR (" + maxQrTtlSeconds + " s): el cobro aun podria pagarse");
        }
        return new JobsSettings(orphan, parse(fraudAlertAfter, "risk-pending.alert-after"),
                parse(fraudTimeoutAfter, "risk-pending.timeout-after"), parse(expiryGrace, "expiry-grace"),
                parse(closeAfter, "close-after"), parse(closeGiveUpAfter, "close-give-up-after"),
                parse(unknownAlertAfter, "unknown.alert-after"), review, batchSize, lookupBatchSize, qrEventType,
                pushEventType);
    }

    /** Metricas Micrometer (si la app tiene {@code MeterRegistry}) mas alertas estructuradas en el log. */
    @Bean
    public PaymentJobsMonitor paymentJobsMonitor(ObjectProvider<MeterRegistry> registry) {
        MeterRegistry meters = registry.getIfAvailable();
        PaymentJobsMonitor logging = new LoggingPaymentJobsMonitor();
        return meters == null ? logging : new CompositePaymentJobsMonitor(new MicrometerPaymentJobsMonitor(meters), logging);
    }

    @Bean
    public PaymentJobsService paymentJobsService(PaymentJobsStore store, PeyClientProvider peyClients,
                                                 PaymentJobEvents events, ReviewCaseService reviewCases,
                                                 PaymentJobsMonitor monitor, Atomic atomic, JobsSettings settings) {
        FormalCases formalCases = reviewCases::openMissingFormalCases;
        return new PaymentJobsService(store, peyClients, events, formalCases, monitor, atomic, settings, Clock.systemUTC());
    }

    @Bean
    public PaymentJobsScheduler paymentJobsScheduler(PaymentJobsService service) {
        return new PaymentJobsScheduler(service);
    }

    private static Duration parse(String value, String name) {
        try {
            return Duration.parse(value.trim());
        } catch (DateTimeParseException invalid) {
            throw new IllegalArgumentException("app.payments.jobs." + name + " debe ser una duracion ISO-8601 (p. ej. PT3M)");
        }
    }
}
