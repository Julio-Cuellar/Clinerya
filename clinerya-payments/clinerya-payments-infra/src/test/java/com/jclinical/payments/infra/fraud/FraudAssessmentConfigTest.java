package com.jclinical.payments.infra.fraud;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * Cableado de B5: la aplicación debe arrancar sin servicio antifraude configurado (el cobro queda cerrado:
 * no hay puerto, I8) y crear el adaptador HTTP cuando la URL y el token están definidos.
 */
class FraudAssessmentConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(FraudAssessmentConfig.class)
            .withBean(ObjectMapper.class, ObjectMapper::new);

    @Test
    void startsWithoutAntifraudPropertiesAndCreatesNoPort() {
        runner.run(context -> {
            assertEquals(null, context.getStartupFailure());
            assertEquals(0, context.getBeansOfType(FraudAssessmentPort.class).size());
        });
    }

    @Test
    void createsTheHttpAdapterWhenBaseUrlAndTokenAreConfigured() {
        runner.withPropertyValues("clinerya.antifraud.base-url=http://antifraud:8000",
                        "clinerya.antifraud.service-token=test-token")
                .run(context -> assertInstanceOf(HttpFraudAssessmentAdapter.class,
                        context.getBean(FraudAssessmentPort.class)));
    }

    @Test
    void testProfileStillProvidesTheStub() {
        runner.withPropertyValues("spring.profiles.active=test")
                .run(context -> assertInstanceOf(ConfigurableFraudAssessmentStub.class,
                        context.getBean(FraudAssessmentPort.class)));
    }
}
