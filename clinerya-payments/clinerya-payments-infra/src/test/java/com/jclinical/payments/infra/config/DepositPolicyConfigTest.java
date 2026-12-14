package com.jclinical.payments.infra.config;

import com.jclinical.core.payments.DepositQuotePort;
import com.jclinical.payments.domain.account.ClinicPeyAccountPort;
import com.jclinical.payments.domain.policy.DepositPolicyPort;
import com.jclinical.payments.domain.policy.DepositPolicyService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;

class DepositPolicyConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(DepositPolicyConfig.class)
            .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class));

    @Test
    void thePortsAreAlwaysAvailable() {
        runner.run(context -> {
            assertNotNull(context.getBean(DepositPolicyPort.class));
            assertNotNull(context.getBean(ClinicPeyAccountPort.class));
        });
    }

    @Test
    void withoutTheExternalLimitsTheServiceIsNotCreatedInsteadOfGuessingThem() {
        runner.run(context -> org.junit.jupiter.api.Assertions.assertEquals(0,
                context.getBeanNamesForType(DepositPolicyService.class).length));
    }

    @Test
    void withBothLimitsTheServiceIsCreated() {
        runner.withPropertyValues(
                        "app.payments.codi.max-charge-cents=5000000",
                        "app.payments.pey.max-qr-ttl-seconds=3600")
                .run(context -> assertNotNull(context.getBean(DepositPolicyService.class)));
    }

    @Test
    void anInvalidLimitStopsTheApplicationFromStarting() {
        runner.withPropertyValues(
                        "app.payments.codi.max-charge-cents=0",
                        "app.payments.pey.max-qr-ttl-seconds=3600")
                .run(context -> org.junit.jupiter.api.Assertions.assertNotNull(context.getStartupFailure()));
        runner.withPropertyValues(
                        "app.payments.codi.max-charge-cents=5000000",
                        "app.payments.pey.max-qr-ttl-seconds=-1")
                .run(context -> org.junit.jupiter.api.Assertions.assertNotNull(context.getStartupFailure()));
    }

    @Test
    void thePublicQuotePortIsPublishedForOtherModulesOnlyWhenTheServiceExists() {
        runner.run(context -> org.junit.jupiter.api.Assertions.assertEquals(0,
                context.getBeanNamesForType(DepositQuotePort.class).length));
        runner.withPropertyValues(
                        "app.payments.codi.max-charge-cents=5000000",
                        "app.payments.pey.max-qr-ttl-seconds=3600")
                .run(context -> assertNotNull(context.getBean(DepositQuotePort.class)));
    }
}
