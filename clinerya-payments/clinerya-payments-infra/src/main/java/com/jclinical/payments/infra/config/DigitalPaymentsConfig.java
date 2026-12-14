package com.jclinical.payments.infra.config;

import com.jclinical.core.payments.PaymentMessageLogPort;
import com.jclinical.payments.domain.digital.DigitalPaymentsPermissionPort;
import com.jclinical.payments.domain.digital.DigitalPaymentsQueryService;
import com.jclinical.payments.domain.digital.DigitalPaymentsReadPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Cableado de Pagos digitales. Se controla solo con {@code app.payments.digital.enabled} (activo por defecto):
 * un {@code @ConditionalOnBean} aquí dependería del orden de carga de las configuraciones y dejaba la API en 404.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DigitalPaymentsProperties.class)
@ConditionalOnProperty(prefix = "app.payments.digital", name = "enabled", havingValue = "true", matchIfMissing = true)
public class DigitalPaymentsConfig {
    @Bean
    DigitalPaymentsQueryService digitalPaymentsQueryService(DigitalPaymentsReadPort reader,
            DigitalPaymentsPermissionPort permissions, ObjectProvider<PaymentMessageLogPort> messageLogs) {
        return new DigitalPaymentsQueryService(reader, messageLogs.getIfAvailable(() -> PaymentMessageLogPort.NONE), permissions);
    }
}
