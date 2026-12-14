package com.jclinical.payments.infra.config;

import com.jclinical.agenda.domain.ports.in.OnlineBookingUseCase;
import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.payments.PaymentRequestContactPort;
import com.jclinical.payments.domain.account.ClinicPeyAccountPort;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort;
import com.jclinical.payments.domain.issuance.*;
import com.jclinical.payments.domain.issuance.async.*;
import com.jclinical.payments.domain.pey.PeyClientProvider;
import com.jclinical.payments.domain.policy.DepositLimits;
import com.jclinical.payments.domain.policy.DepositPolicyPort;
import com.jclinical.payments.domain.tx.Atomic;
import com.jclinical.payments.infra.adapters.out.crossmodule.AgendaHoldRenewalAdapter;
import com.jclinical.payments.infra.adapters.out.crossmodule.CorePayerContactAdapter;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcPreQrSignals;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcIssuanceStore;
import com.jclinical.payments.infra.issuance.HmacPatientPseudonymizer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Cableado del intake y worker H3; con la bandera raíz apagada se conservan los listeners legacy. */
@Configuration
@ConditionalOnProperty(prefix = "app.payments.codi.async-issuance", name = "enabled", havingValue = "true")
public class AsyncIssuanceConfig {

    @Bean
    public AsyncIssuanceSettings asyncIssuanceSettings(
            @Value("${app.payments.codi.async-issuance.max-in-flight-global:4}") int global,
            @Value("${app.payments.codi.async-issuance.max-in-flight-per-clinic:1}") int clinic,
            @Value("${app.payments.codi.async-issuance.queue-cap-global:100}") int queueGlobal,
            @Value("${app.payments.codi.async-issuance.queue-cap-per-clinic:10}") int queueClinic,
            @Value("${app.payments.codi.async-issuance.lease:PT120S}") String lease,
            @Value("${app.payments.codi.async-issuance.start-margin:PT2M}") String startMargin,
            @Value("${app.payments.codi.async-issuance.min-delivery-margin:PT2M}") String deliveryMargin,
            @Value("${app.payments.codi.async-issuance.shutdown-wait:PT50S}") String shutdownWait) {
        return new AsyncIssuanceSettings(global, clinic, queueGlobal, queueClinic, Duration.parse(lease),
                Duration.parse(startMargin), Duration.parse(deliveryMargin), Duration.parse(shutdownWait));
    }

    @Bean
    public PreQrSignalsPort asyncPreQrSignalsPort(JdbcTemplate jdbc) { return new JdbcPreQrSignals(jdbc); }

    /** Store de intents compartido por la aceptación y el worker cuando el modo async está activo. */
    @Bean
    public IssuanceStore asyncIssuanceStore(JdbcTemplate jdbc) { return new JdbcIssuanceStore(jdbc); }

    @Bean
    public PayerContactPort asyncPayerContactPort(PaymentRequestContactPort contacts) {
        return new CorePayerContactAdapter(contacts);
    }

    @Bean
    public HoldRenewalPort asyncHoldRenewalPort(OnlineBookingUseCase booking) {
        return new AgendaHoldRenewalAdapter(booking);
    }

    @Bean
    public PatientPseudonymizer asyncPatientPseudonymizer(
            @Value("${app.payments.antifraud.patient-hmac-secret}") String secret,
            @Value("${app.payments.antifraud.patient-hmac-kid:v1}") String keyId) {
        return new HmacPatientPseudonymizer(secret, keyId);
    }

    @Bean
    public IssuanceSettings issuanceSettings(
            @Value("${app.payments.codi.channel:QR}") String channel,
            @Value("${app.payments.codi.max-reissues:2}") int maxReissues,
            @Value("${app.payments.codi.hold-margin:PT10M}") String holdMargin,
            @Value("${app.payments.codi.max-charge-cents}") long maxChargeCents,
            @Value("${app.payments.pey.max-qr-ttl-seconds}") long maxQrTtlSeconds,
            @Value("${app.payments.codi.concept:Anticipo de cita}") String concept) {
        var mode = com.jclinical.payments.domain.pey.PeyChargeMode.valueOf(channel.strip().toUpperCase(Locale.ROOT));
        if (mode == com.jclinical.payments.domain.pey.PeyChargeMode.PUSH) {
            throw new IllegalArgumentException("H3: el canal PUSH queda fuera del piloto de emisión asíncrona");
        }
        if (mode != com.jclinical.payments.domain.pey.PeyChargeMode.QR) {
            throw new IllegalArgumentException("La emisión asíncrona de H3 requiere canal QR");
        }
        return new IssuanceSettings(mode, maxReissues, Duration.parse(holdMargin.strip()),
                new DepositLimits(maxChargeCents, Duration.ofSeconds(maxQrTtlSeconds)), concept);
    }

    @Bean
    public IssuanceAcceptancePort issuanceAcceptancePort(IssuanceStore issuance, PayerContactPort contacts,
            PatientPseudonymizer pseudonymizer, DomainEventPublisherPort events, IssuanceJobStore jobs,
            Atomic atomic, IssuanceSettings settings, AsyncIssuanceSettings asyncSettings,
            ObjectProvider<IssuanceMetricsPort> metricsProvider) {
        IssuanceMetricsPort metrics = metricsProvider.getIfAvailable(() -> IssuanceMetricsPort.NOOP);
        return new IssuanceAcceptanceService(issuance, contacts, pseudonymizer, events, jobs, atomic, settings,
                asyncSettings, metrics, Clock.systemUTC());
    }

    @Bean
    public IssuanceWorker issuanceWorker(IssuanceStore issuance, IssuanceJobStore jobs,
            IssuanceReceiptStore receipts, ClinicPeyAccountPort accounts, DepositPolicyPort policies,
            FraudAssessmentPort fraud, PreQrSignalsPort signals, HoldRenewalPort holds, PeyClientProvider peyClients,
            DomainEventPublisherPort events, Atomic atomic, IssuanceSettings settings,
            AsyncIssuanceSettings asyncSettings, ObjectProvider<IssuanceMetricsPort> metricsProvider) {
        IssuanceMetricsPort metrics = metricsProvider.getIfAvailable(() -> IssuanceMetricsPort.NOOP);
        return new IssuanceWorker(issuance, jobs, receipts, accounts, policies, fraud, signals, holds, peyClients,
                events, atomic, settings, asyncSettings, metrics, Clock.systemUTC());
    }

    @Bean(destroyMethod = "shutdown")
    public ThreadPoolExecutor issuanceWorkerExecutor(AsyncIssuanceSettings settings) {
        return new ThreadPoolExecutor(settings.maxInFlightGlobal(), settings.maxInFlightGlobal(), 0,
                TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(settings.maxInFlightGlobal()), runnable -> {
                    Thread thread = new Thread(runnable, "payments-codi-issuance");
                    thread.setDaemon(true);
                    return thread;
                }, new ThreadPoolExecutor.AbortPolicy());
    }

    @Bean
    @ConditionalOnProperty(prefix = "app.payments.codi.async-issuance.worker", name = "enabled", havingValue = "true", matchIfMissing = true)
    public IssuanceWorkerScheduler issuanceWorkerScheduler(IssuanceJobStore jobs, IssuanceWorker worker,
            AsyncIssuanceSettings settings, ThreadPoolExecutor issuanceWorkerExecutor,
            ObjectProvider<IssuanceMetricsPort> metricsProvider) {
        return new IssuanceWorkerScheduler(jobs, worker, settings, issuanceWorkerExecutor,
                metricsProvider.getIfAvailable(() -> IssuanceMetricsPort.NOOP), Clock.systemUTC());
    }
}
