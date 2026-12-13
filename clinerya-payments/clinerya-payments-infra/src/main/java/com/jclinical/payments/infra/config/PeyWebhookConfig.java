package com.jclinical.payments.infra.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.payments.domain.account.ClinicPeyCredentialsPort;
import com.jclinical.payments.domain.webhook.PeyWebhookService;
import com.jclinical.payments.domain.webhook.StandardWebhookSignature;
import com.jclinical.payments.infra.adapters.in.web.JacksonPeyWebhookPayloadReader;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcPeyWebhookInbox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.util.Optional;

/** Ensambla la recepción por clínica y configura la ruta global obsoleta si tiene secreto de entorno. */
@Configuration
public class PeyWebhookConfig {

    private static final Logger log = LoggerFactory.getLogger(PeyWebhookConfig.class);

    /** Configura la tolerancia en segundos. El reloj de recepción y verificación está en UTC. */
    @Bean
    public PeyWebhookService peyWebhookService(
            @Value("${app.payments.pey.webhook.secret:}") String secret,
            @Value("${app.payments.pey.webhook.tolerance-seconds:300}") long toleranceSeconds,
            ObjectMapper objectMapper,
            JdbcTemplate jdbcTemplate,
            ClinicPeyCredentialsPort credentials) {
        Optional<StandardWebhookSignature> signature = signature(secret, toleranceSeconds);
        return new PeyWebhookService(credentials, signature, toleranceSeconds,
                new JacksonPeyWebhookPayloadReader(objectMapper), new JdbcPeyWebhookInbox(jdbcTemplate),
                Clock.systemUTC());
    }

    static Optional<StandardWebhookSignature> signature(String secret, long toleranceSeconds) {
        if (secret == null || secret.isBlank()) {
            log.warn("Secreto global sin configurar: la ruta obsoleta del webhook de Pey está deshabilitada.");
            return Optional.empty();
        }
        // Un secreto mal formado es un error de configuracion: la app no arranca.
        return Optional.of(new StandardWebhookSignature(secret, toleranceSeconds));
    }
}
