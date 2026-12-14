package com.jclinical.payments.infra.config;

import com.jclinical.payments.domain.digital.DigitalPaymentsReadPort;
import com.jclinical.payments.domain.digital.PaymentStaffActionStore;
import com.jclinical.payments.domain.digital.ResendFactsPort;
import com.jclinical.payments.domain.pey.PeyCallEvidencePort;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcDigitalPaymentsReader;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcPaymentStaffActions;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcPeyCallEvidence;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcResendFacts;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;

/** Ensambla persistencia de evidencia HTTP y consultas de Pagos digitales. */
@Configuration(proxyBeanMethods = false)
public class DigitalPaymentsPersistenceConfig {
    @Bean
    public PeyCallEvidencePort peyCallEvidencePort(DataSource dataSource) {
        return new JdbcPeyCallEvidence(dataSource);
    }

    @Bean
    public DigitalPaymentsReadPort digitalPaymentsReadPort(JdbcTemplate jdbc) {
        return new JdbcDigitalPaymentsReader(jdbc);
    }

    @Bean
    public PaymentStaffActionStore paymentStaffActionStore(JdbcTemplate jdbc) {
        return new JdbcPaymentStaffActions(jdbc);
    }

    @Bean
    public ResendFactsPort resendFactsPort(JdbcTemplate jdbc) {
        return new JdbcResendFacts(jdbc);
    }
}
