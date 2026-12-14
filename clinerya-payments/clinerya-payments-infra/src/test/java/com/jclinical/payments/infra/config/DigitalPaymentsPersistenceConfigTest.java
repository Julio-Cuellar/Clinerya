package com.jclinical.payments.infra.config;

import com.jclinical.payments.domain.digital.PaymentStaffActionStore;
import com.jclinical.payments.domain.digital.ResendFactsPort;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcPaymentStaffActions;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcResendFacts;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;

class DigitalPaymentsPersistenceConfigTest {
    @Test void registersJdbcActionAndResendAdapters() {
        var config = new DigitalPaymentsPersistenceConfig();
        var jdbc = new JdbcTemplate(new DriverManagerDataSource());
        PaymentStaffActionStore actions = config.paymentStaffActionStore(jdbc);
        ResendFactsPort facts = config.resendFactsPort(jdbc);
        assertInstanceOf(JdbcPaymentStaffActions.class, actions);
        assertInstanceOf(JdbcResendFacts.class, facts);
    }
}
