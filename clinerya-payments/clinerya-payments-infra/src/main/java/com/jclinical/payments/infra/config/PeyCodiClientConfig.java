package com.jclinical.payments.infra.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.payments.domain.codi.PeyCodiQrPort;
import com.jclinical.payments.domain.account.ClinicPeyCredentialsPort;
import com.jclinical.payments.infra.adapters.out.pey.PeyCodiQrClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

import java.net.URI;

/** Wires the server-side Pey CoDi client. The API key is never exposed outside this backend adapter. */
@Configuration
public class PeyCodiClientConfig {

    private static final String DEFAULT_BASE_URL = "https://api.pey.mx";

    @Bean
    public PeyCodiQrPort peyCodiQrPort(
            @Value("${PEY_CODI_BASE_URL:https://api.pey.mx}") String configuredBaseUrl,
            ClinicPeyCredentialsPort clinicCredentials,
            ObjectMapper objectMapper) {
        String baseUrl = configuredBaseUrl == null || configuredBaseUrl.isBlank()
                ? DEFAULT_BASE_URL
                : configuredBaseUrl.strip();
        URI baseUri = URI.create(baseUrl);
        if (!baseUri.isAbsolute() || baseUri.getHost() == null
                || !("https".equalsIgnoreCase(baseUri.getScheme()) || "http".equalsIgnoreCase(baseUri.getScheme()))
                || baseUri.getUserInfo() != null || baseUri.getQuery() != null || baseUri.getFragment() != null) {
            throw new IllegalArgumentException("PEY_CODI_BASE_URL debe ser una URL http(s) absoluta sin credenciales ni query.");
        }

        RestClient restClient = RestClient.builder().baseUrl(baseUri.toString()).build();
        return new PeyCodiQrClient(restClient, clinicCredentials, objectMapper);
    }
}
