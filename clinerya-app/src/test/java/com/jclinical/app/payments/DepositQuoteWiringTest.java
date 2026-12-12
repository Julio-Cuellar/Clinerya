package com.jclinical.app.payments;

import com.jclinical.automation.domain.model.AppointmentRequest;
import com.jclinical.automation.domain.ports.out.DepositDecisionPort;
import com.jclinical.automation.infra.adapters.out.crossmodule.QuotedDepositDecisionAdapter;
import com.jclinical.automation.infra.config.AutomationDepositConfig;
import com.jclinical.core.notifications.NotificationPublisherPort;
import com.jclinical.payments.domain.account.ClinicPeyAccount;
import com.jclinical.payments.domain.account.ClinicPeyAccountPort;
import com.jclinical.payments.domain.policy.DepositPolicy;
import com.jclinical.payments.domain.policy.DepositPolicyPort;
import com.jclinical.payments.infra.config.DepositPolicyConfig;
import com.jclinical.treatments.domain.model.PricingType;
import com.jclinical.treatments.domain.ports.in.PublicTreatmentCatalogUseCase;
import com.jclinical.treatments.domain.ports.in.PublicTreatmentCatalogUseCase.PublicService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A3: cableado real entre modulos. Payments publica el contrato de core, Automation lo consume y la decision que ve
 * la solicitud es la de la politica de la clinica; sin los limites de Payments nadie exige anticipo.
 */
class DepositQuoteWiringTest {

    private static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID SERVICE = UUID.fromString("30000000-0000-0000-0000-000000000001");
    private static final UUID BANK = UUID.fromString("a0000000-0000-0000-0000-000000000001");

    private final List<NotificationPublisherPort.NotificationCommand> notices = new ArrayList<>();

    private ApplicationContextRunner runner(DepositPolicy policy, ClinicPeyAccount account) {
        PublicTreatmentCatalogUseCase catalog = mock(PublicTreatmentCatalogUseCase.class);
        when(catalog.assistantServices(CLINIC)).thenReturn(List.of(new PublicService(SERVICE, "Consulta", null,
                "desc", PricingType.FIXED, new BigDecimal("800.00"), 30)));
        DepositPolicyPort policies = new DepositPolicyPort() {
            @Override
            public Optional<DepositPolicy> findByClinic(UUID clinicId) {
                return Optional.ofNullable(policy);
            }

            @Override
            public void save(DepositPolicy ignored) {
            }
        };
        ClinicPeyAccountPort accounts = new ClinicPeyAccountPort() {
            @Override
            public Optional<ClinicPeyAccount> findByClinic(UUID clinicId) {
                return Optional.ofNullable(account);
            }

            @Override
            public void save(ClinicPeyAccount ignored) {
            }
        };
        return new ApplicationContextRunner()
                .withAllowBeanDefinitionOverriding(true)
                .withUserConfiguration(DepositPolicyConfig.class, AutomationDepositConfig.class)
                .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
                .withBean("depositPolicyPort", DepositPolicyPort.class, () -> policies)
                .withBean("clinicPeyAccountPort", ClinicPeyAccountPort.class, () -> accounts)
                .withBean(PublicTreatmentCatalogUseCase.class, () -> catalog)
                .withBean(NotificationPublisherPort.class, () -> notices::add);
    }

    private static AppointmentRequest request() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 12, 9, 0);
        return new AppointmentRequest(UUID.randomUUID(), CLINIC, UUID.randomUUID(), UUID.randomUUID(), "Ana", "5215512345678",
                UUID.randomUUID(), "Dra. B", now.plusDays(1), now.plusDays(1).plusMinutes(30), UUID.randomUUID(),
                AppointmentRequest.Status.PENDING, List.of(), null, null, now, null, null, SERVICE);
    }

    private static final String[] LIMITS = {"app.payments.codi.max-charge-cents=5000000",
            "app.payments.pey.max-qr-ttl-seconds=3600"};

    @Test
    void thePolicyOfTheClinicDecidesTheDepositThatAutomationSees() {
        runner(DepositPolicy.percent(CLINIC, true, 2_000, Duration.ofMinutes(30)),
                new ClinicPeyAccount(CLINIC, "acct_1", BANK, null, true))
                .withPropertyValues(LIMITS)
                .run(context -> {
                    DepositDecisionPort port = context.getBean(DepositDecisionPort.class);
                    assertTrue(port instanceof QuotedDepositDecisionAdapter);
                    // 20 % de 800.00 MXN = 160.00 MXN = 16 000 centavos
                    assertEquals(16_000L, port.decide(request()).depositCents());
                });
    }

    @Test
    void aPolicyThatCannotBeChargedIsNoDepositPlusAReviewNotice() {
        runner(DepositPolicy.fixed(CLINIC, true, 15_000L, Duration.ofMinutes(30)), null)
                .withPropertyValues(LIMITS)
                .run(context -> {
                    assertEquals(0L, context.getBean(DepositDecisionPort.class).decide(request()).depositCents());
                    assertEquals(1, notices.size());
                });
    }

    @Test
    void withoutThePaymentsLimitsNobodyIsAskedForADeposit() {
        runner(DepositPolicy.fixed(CLINIC, true, 15_000L, Duration.ofMinutes(30)),
                new ClinicPeyAccount(CLINIC, "acct_1", BANK, null, true))
                .run(context -> assertEquals(0L,
                        context.getBean(DepositDecisionPort.class).decide(request()).depositCents()));
    }
}
