package com.jclinical.payments.infra.config;

import com.jclinical.core.security.crypto.FieldCipher;
import com.jclinical.payments.domain.account.ClinicPeyCredentialsPort;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class PeyCredentialsConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PeyCredentialsConfig.class, AutomationCipherFixture.class)
            .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
            .withPropertyValues("medicloud.security.encryption-key=pey_test_master_key",
                    "medicloud.security.key-store-dir=", "app.payments.codi.issuance-enabled=false");

    @Test
    void registersTheCredentialsPortAndResolvesBothCipherBeansByNameWithoutIssuance() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(ClinicPeyCredentialsPort.class);
            assertThat(context.getBeansOfType(FieldCipher.class))
                    .containsOnlyKeys("automationFieldCipher", "paymentsFieldCipher");
            FieldCipher automation = context.getBean("automationFieldCipher", FieldCipher.class);
            FieldCipher payments = context.getBean("paymentsFieldCipher", FieldCipher.class);
            assertThat(context.getBean(AutomationConsumer.class).cipher()).isSameAs(automation);
            assertThat(payments).isNotSameAs(automation);

            String ciphertext = payments.encrypt("pey_test_cipher_probe");
            assertThat(ciphertext).startsWith(FieldCipher.PREFIX_V2);
            assertThat(automation.decrypt(ciphertext)).isEqualTo("pey_test_cipher_probe");
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class AutomationCipherFixture {

        @Bean
        FieldCipher automationFieldCipher() {
            return FieldCipher.fromConfiguration("pey_test_master_key", null);
        }

        @Bean
        AutomationConsumer consumer(FieldCipher automationFieldCipher) {
            return new AutomationConsumer(automationFieldCipher);
        }
    }

    record AutomationConsumer(FieldCipher cipher) {
    }
}
