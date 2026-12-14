package com.jclinical.payments.infra.config;

import com.jclinical.core.payments.PaymentMessageLogPort;
import com.jclinical.payments.domain.digital.DigitalPaymentsPermissionPort;
import com.jclinical.payments.domain.digital.DigitalPaymentsQueryService;
import com.jclinical.payments.domain.digital.DigitalPaymentsReadPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Cableado opcional: se activa al registrar el lector del frente A, el permiso y un resolver de usuario. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DigitalPaymentsProperties.class)
@ConditionalOnProperty(prefix = "app.payments.digital", name = "enabled", havingValue = "true", matchIfMissing = true)
public class DigitalPaymentsConfig {
    @Bean
    @ConditionalOnBean({DigitalPaymentsReadPort.class, DigitalPaymentsPermissionPort.class})
    DigitalPaymentsQueryService digitalPaymentsQueryService(DigitalPaymentsReadPort reader,
            DigitalPaymentsPermissionPort permissions, ObjectProvider<PaymentMessageLogPort> messageLogs) {
        return new DigitalPaymentsQueryService(reader, messageLogs.getIfAvailable(() -> PaymentMessageLogPort.NONE), permissions);
    }
}
