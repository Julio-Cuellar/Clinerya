package com.jclinical.billing.infra.config;

import com.jclinical.billing.domain.ports.out.ClinicEntitlementRepositoryPort;
import com.jclinical.billing.domain.ports.out.BillingOutboxPort;
import com.jclinical.billing.domain.ports.out.EntitlementAuditPort;
import com.jclinical.billing.domain.ports.out.TransactionRunnerPort;
import com.jclinical.billing.infra.adapters.out.persistence.BillingOutboxStore;
import com.jclinical.billing.infra.adapters.out.persistence.JdbcBillingOutbox;
import com.jclinical.billing.infra.adapters.out.persistence.JdbcBillingOutboxStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.core.events.DomainEventPublisherPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import com.jclinical.billing.domain.service.ClinicPlanService;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Cableado de los servicios de plan de billing y de su bandeja de salida de eventos. */
@Configuration
public class BillingDomainConfig {

    /** Este bean también satisface {@code ClinicPlanEntitlementPort} para el resto de módulos. */
    @Bean
    public ClinicPlanService clinicPlanService(
            ClinicEntitlementRepositoryPort repository,
            EntitlementAuditPort audit,
            BillingOutboxPort outbox,
            @Value("${app.billing.plan-cache-ttl-seconds:30}") long cacheTtlSeconds) {
        return new ClinicPlanService(repository, audit, outbox, Clock.systemUTC(), Duration.ofSeconds(cacheTtlSeconds));
    }

    @Bean
    public TransactionRunnerPort billingTransactionRunner(PlatformTransactionManager transactionManager) {
        return new SpringTransactionRunner(transactionManager);
    }

    @Bean
    public BillingOutboxPort billingOutbox(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        return new JdbcBillingOutbox(jdbc, objectMapper);
    }

    @Bean
    public BillingOutboxStore billingOutboxStore(JdbcTemplate jdbc) {
        return new JdbcBillingOutboxStore(jdbc);
    }

    @Bean
    public BillingOutboxDispatcher billingOutboxDispatcher(
            BillingOutboxStore store,
            DomainEventPublisherPort publisher,
            ObjectMapper objectMapper,
            TransactionRunnerPort transactions,
            @Value("${app.billing.outbox.batch-size:100}") int batchSize) {
        return new BillingOutboxDispatcher(store, publisher, objectMapper, transactions, Clock.systemUTC(), batchSize);
    }
}
