package com.jclinical.payments.infra.config;

import com.jclinical.payments.domain.digital.DigitalPaymentDetailData;
import com.jclinical.payments.domain.digital.DigitalPaymentsFilter;
import com.jclinical.payments.domain.digital.DigitalPaymentsPage;
import com.jclinical.payments.domain.digital.DigitalPaymentsPermissionPort;
import com.jclinical.payments.domain.digital.DigitalPaymentsQueryService;
import com.jclinical.payments.domain.digital.DigitalPaymentsReadPort;
import com.jclinical.payments.domain.digital.DigitalPaymentsSummary;
import com.jclinical.payments.domain.digital.PaymentStaffActionStore;
import com.jclinical.payments.domain.digital.ResendFactsPort;
import com.jclinical.payments.domain.tx.Atomic;
import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.payments.infra.adapters.in.web.DigitalPaymentsController;
import com.jclinical.payments.infra.adapters.in.web.PeySettingsController;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Regresión: en la app real el servicio y el controlador se descartaban en silencio (404) porque
 * {@code @ConditionalOnBean} dependía del orden en que Spring cargaba las clases de configuración.
 * Aquí la configuración de Pagos digitales se registra ANTES de quien aporta el lector y los permisos.
 */
class DigitalPaymentsWiringTest {
    @Configuration(proxyBeanMethods = false)
    static class Providers {
        @Bean DigitalPaymentsReadPort reader() {
            return new DigitalPaymentsReadPort() {
                @Override public DigitalPaymentsPage list(UUID clinicId, DigitalPaymentsFilter filter) { return null; }
                @Override public DigitalPaymentsSummary summary(UUID clinicId) { return null; }
                @Override public Optional<DigitalPaymentDetailData> detail(UUID clinicId, UUID intentId) { return Optional.empty(); }
            };
        }
        @Bean DigitalPaymentsPermissionPort permissions() {
            return new DigitalPaymentsPermissionPort() {
                @Override public boolean canView(UUID userId, UUID clinicId) { return true; }
                @Override public boolean canManage(UUID userId, UUID clinicId) { return false; }
            };
        }
        @Bean PeySettingsController.ActingUserResolver users() { return principal -> UUID.randomUUID(); }
        @Bean PaymentStaffActionStore staffActions() { return mock(PaymentStaffActionStore.class); }
        @Bean ResendFactsPort resendFacts() { return (clinicId, intentId) -> Optional.empty(); }
        @Bean DomainEventPublisherPort events() { return mock(DomainEventPublisherPort.class); }
        @Bean Atomic atomic() { return Atomic.NONE; }
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner();

    @Test
    void registersServiceAndControllerRegardlessOfConfigurationOrder() {
        runner.withUserConfiguration(DigitalPaymentsConfig.class, DigitalPaymentsController.class, Providers.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(DigitalPaymentsQueryService.class);
                    assertThat(context).hasSingleBean(DigitalPaymentsController.class);
                });
    }

    @Test
    void canBeSwitchedOffExplicitly() {
        runner.withPropertyValues("app.payments.digital.enabled=false")
                .withUserConfiguration(DigitalPaymentsConfig.class, DigitalPaymentsController.class, Providers.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(DigitalPaymentsQueryService.class);
                    assertThat(context).doesNotHaveBean(DigitalPaymentsController.class);
                });
    }
}
