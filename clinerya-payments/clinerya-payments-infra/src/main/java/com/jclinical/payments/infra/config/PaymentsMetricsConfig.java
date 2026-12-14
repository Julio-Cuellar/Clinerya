package com.jclinical.payments.infra.config;

import com.jclinical.payments.domain.issuance.async.IssuanceMetricsPort;
import com.jclinical.payments.infra.issuance.MicrometerIssuanceMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Cableado opcional de métricas H3. */
@Configuration(proxyBeanMethods = false)
public class PaymentsMetricsConfig {
    @Bean
    IssuanceMetricsPort issuanceMetricsPort(ObjectProvider<MeterRegistry> registries) {
        MeterRegistry registry = registries.getIfAvailable();
        return registry == null ? IssuanceMetricsPort.NOOP : new MicrometerIssuanceMetrics(registry);
    }
}
