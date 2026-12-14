package com.jclinical.automation.infra.config;

import com.jclinical.automation.domain.ports.out.DepositDecisionPort;
import com.jclinical.automation.infra.adapters.out.crossmodule.NoDepositDecisionAdapter;
import com.jclinical.automation.infra.adapters.out.crossmodule.QuotedDepositDecisionAdapter;
import com.jclinical.core.notifications.NotificationPublisherPort;
import com.jclinical.core.payments.DepositQuotePort;
import com.jclinical.core.payments.DepositQuoteResult;
import com.jclinical.treatments.domain.ports.in.PublicTreatmentCatalogUseCase;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Primary;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * A3: el bean de la decision de anticipo es uno solo y explicito (sin {@code @Primary} oculto). Con el contrato
 * publico de cotizacion de Payments en el contexto, es el adaptador real; sin el (limites no configurados,
 * fail-closed) conserva el comportamiento anterior: sin anticipo.
 */
class AutomationDepositConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(AutomationDepositConfig.class)
            .withBean(PublicTreatmentCatalogUseCase.class, () -> mock(PublicTreatmentCatalogUseCase.class));

    @Test
    void withThePublicQuotePortTheRealAdapterReplacesTheDefault() {
        runner.withBean(DepositQuotePort.class, () -> (clinicId, total) -> DepositQuoteResult.required(15_000L))
                .withBean(NotificationPublisherPort.class, () -> mock(NotificationPublisherPort.class))
                .run(context -> {
                    assertEquals(1, context.getBeansOfType(DepositDecisionPort.class).size());
                    assertTrue(context.getBean(DepositDecisionPort.class) instanceof QuotedDepositDecisionAdapter);
                });
    }

    @Test
    void withoutThePublicQuotePortNothingRequiresADeposit() {
        runner.run(context -> {
            assertEquals(1, context.getBeansOfType(DepositDecisionPort.class).size());
            assertTrue(context.getBean(DepositDecisionPort.class) instanceof NoDepositDecisionAdapter);
        });
    }

    @Test
    void theDepositBeanIsNotMarkedPrimaryNorHidesAnotherOne() {
        runner.withBean(DepositQuotePort.class, () -> (clinicId, total) -> DepositQuoteResult.notRequired())
                .run(context -> {
                    assertFalse(context.getBeanFactory().getBeanDefinition("automationDepositDecision").isPrimary());
                    assertTrue(java.util.Arrays.stream(AutomationDepositConfig.class.getDeclaredMethods())
                            .noneMatch(method -> method.isAnnotationPresent(Primary.class)));
                });
    }
}
