package com.jclinical.billing.infra.config;

import com.jclinical.billing.domain.ports.out.ClinicEntitlementRepositoryPort;
import com.jclinical.billing.domain.ports.out.EntitlementAuditPort;
import com.jclinical.billing.domain.service.ClinicPlanService;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class BillingDomainConfig {

    /** Este bean también satisface {@code ClinicPlanEntitlementPort} para el resto de módulos. */
    @Bean
    public ClinicPlanService clinicPlanService(
            ClinicEntitlementRepositoryPort repository,
            EntitlementAuditPort audit,
            @Value("${app.billing.plan-cache-ttl-seconds:30}") long cacheTtlSeconds) {
        return new ClinicPlanService(repository, audit, Clock.systemUTC(), Duration.ofSeconds(cacheTtlSeconds));
    }
}
