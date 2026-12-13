package com.jclinical.payments.infra.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.payments.domain.account.ClinicPeyCredentialsPort;
import com.jclinical.payments.domain.webhook.PeyWebhookService;
import com.jclinical.payments.infra.adapters.in.web.PeyWebhookController;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class PeyWebhookConfigTest {

    private static final String TEST_SECRET = "whsec_" + Base64.getEncoder().encodeToString(
            "secreto-global-de-prueba".getBytes(StandardCharsets.UTF_8));

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PeyWebhookConfig.class, PeyWebhookController.class, PeyWebhookController.Legacy.class)
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
            .withBean(ClinicPeyCredentialsPort.class, () -> mock(ClinicPeyCredentialsPort.class));

    @Test
    void theClinicEndpointStartsWithoutALegacySecret() {
        runner.run(context -> assertThat(context).hasSingleBean(PeyWebhookService.class)
                .hasSingleBean(PeyWebhookController.class).doesNotHaveBean(PeyWebhookController.Legacy.class));
    }

    @Test
    void theGlobalSecretRegistersTheLegacyEndpoint() {
        runner.withPropertyValues("app.payments.pey.webhook.secret=" + TEST_SECRET)
                .run(context -> assertThat(context).hasSingleBean(PeyWebhookController.Legacy.class));
    }

    @Test
    void withoutASecretTheWebhookIsDisabledInsteadOfOpen() {
        assertTrue(PeyWebhookConfig.signature("", 300).isEmpty());
        assertTrue(PeyWebhookConfig.signature(null, 300).isEmpty());
    }

    @Test
    void aMalformedSecretStopsTheApplicationFromStarting() {
        assertThrows(IllegalArgumentException.class, () -> PeyWebhookConfig.signature("whsec_%%%", 300));
    }

    @Test
    void aValidSecretEnablesTheSignature() {
        assertTrue(PeyWebhookConfig.signature(TEST_SECRET, 300).isPresent());
    }
}
