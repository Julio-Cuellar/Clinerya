package com.jclinical.payments.infra.fraud;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort;
import java.net.URI;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration
public class FraudAssessmentConfig {
    /**
     * Adaptador HTTP del antifraude. Solo existe cuando {@code clinerya.antifraud.base-url} está configurada:
     * sin servicio antifraude no hay puerto y por tanto no se emite ningún cobro (fail-closed, I8); la
     * aplicación arranca igual.
     */
    @Bean @Profile("!test") @ConditionalOnProperty("clinerya.antifraud.base-url")
    FraudAssessmentPort httpFraudAssessmentPort(@Value("${clinerya.antifraud.base-url}") URI baseUrl,
            @Value("${clinerya.antifraud.service-token}") String token, ObjectMapper mapper) {
        return new HttpFraudAssessmentAdapter(baseUrl, token, mapper);
    }
    @Bean @Profile("test")
    FraudAssessmentPort testFraudAssessmentPort(@Value("${clinerya.antifraud.stub-decision:BLOCK}") FraudAssessmentPort.Decision decision) {
        return new ConfigurableFraudAssessmentStub(decision);
    }
}
