package com.jclinical.payments.infra.config;

import com.jclinical.core.payments.PaymentMessageLogPort;
import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.payments.domain.digital.DigitalPaymentsPermissionPort;
import com.jclinical.payments.domain.digital.DigitalPaymentsQueryService;
import com.jclinical.payments.domain.digital.DigitalPaymentsReadPort;
import com.jclinical.payments.domain.digital.DigitalPaymentActionsService;
import com.jclinical.payments.domain.digital.PaymentStaffActionStore;
import com.jclinical.payments.domain.digital.ResendFactsPort;
import com.jclinical.payments.domain.tx.Atomic;
import com.jclinical.payments.infra.adapters.in.messaging.StaffActionProcessedListener;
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
            DigitalPaymentsPermissionPort permissions, ObjectProvider<PaymentMessageLogPort> messageLogs,
            ObjectProvider<PaymentStaffActionStore> actions, DigitalPaymentsProperties properties) {
        return new DigitalPaymentsQueryService(reader, messageLogs.getIfAvailable(() -> PaymentMessageLogPort.NONE), permissions,
                java.time.Clock.systemUTC(), actions.getIfAvailable(), properties.getResendMaxPerHour(), properties.getResendMinimumIntervalMinutes());
    }

    @Bean
    DigitalPaymentActionsService digitalPaymentActionsService(ResendFactsPort facts, PaymentStaffActionStore actions,
            DigitalPaymentsPermissionPort permissions, DomainEventPublisherPort events, Atomic atomic,
            DigitalPaymentsProperties properties) {
        return new DigitalPaymentActionsService(facts, actions, permissions, events, atomic, java.time.Clock.systemUTC(),
                properties.getResendMaxPerHour(), properties.getResendMinimumIntervalMinutes());
    }

    @Bean
    StaffActionProcessedListener staffActionProcessedListener(PaymentStaffActionStore actions, Atomic atomic) {
        return new StaffActionProcessedListener(actions, atomic);
    }
}
