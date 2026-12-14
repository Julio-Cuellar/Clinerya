package com.jclinical.payments.infra.pey;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.payments.domain.account.ClinicPeyCredentialsPort;
import com.jclinical.payments.domain.pey.PeyClientProvider;
import com.jclinical.payments.domain.pey.PeyCallEvidencePort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;

/** Configura la salida a Pey con una URL y timeouts compartidos y credenciales por clínica. */
@Configuration(proxyBeanMethods = false)
public class PeyClientConfiguration {
    @Bean
    @ConditionalOnProperty(name = "app.payments.pey.base-url")
    PeyClientProvider peyClientProvider(
            @Value("${app.payments.pey.base-url}") String baseUrl,
            @Value("${app.payments.pey.connect-timeout-ms:3000}") long connectTimeoutMs,
            @Value("${app.payments.pey.read-timeout-ms:55000}") long readTimeoutMs,
            @Value("${app.payments.pey.total-timeout-ms:60000}") long totalTimeoutMs,
            ClinicPeyCredentialsPort credentials,
            ObjectMapper mapper,
            ObjectProvider<PeyCallEvidencePort> evidenceProvider) {
        PeyCallEvidencePort evidence = evidenceProvider.getIfAvailable(() -> PeyCallEvidencePort.NOOP);
        return new ClinicPeyClientProvider(credentials, URI.create(baseUrl), mapper, Clock.systemUTC(),
                Duration.ofMillis(connectTimeoutMs), Duration.ofMillis(readTimeoutMs), Duration.ofMillis(totalTimeoutMs), evidence);
    }
}
