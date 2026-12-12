package com.jclinical.payments.infra.pey;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.payments.domain.pey.PeyClient;
import com.jclinical.payments.domain.secret.PeyApiKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;

/** Configura el cliente de salida. La llave solo se materializa dentro del módulo Payments. */
@Configuration
public class PeyClientConfiguration {
    @Bean
    @ConditionalOnProperty(name = "app.payments.pey.api-key")
    PeyClient peyClient(
            @Value("${app.payments.pey.base-url}") String baseUrl,
            @Value("${app.payments.pey.api-key}") String apiKey,
            @Value("${app.payments.pey.connect-timeout-ms:1000}") long connectTimeoutMs,
            @Value("${app.payments.pey.read-timeout-ms:3000}") long readTimeoutMs,
            @Value("${app.payments.pey.total-timeout-ms:5000}") long totalTimeoutMs,
            ObjectMapper mapper) {
        return new HttpPeyClient(URI.create(baseUrl), PeyApiKey.of(apiKey), mapper, Clock.systemUTC(),
                Duration.ofMillis(connectTimeoutMs), Duration.ofMillis(readTimeoutMs), Duration.ofMillis(totalTimeoutMs));
    }
}
