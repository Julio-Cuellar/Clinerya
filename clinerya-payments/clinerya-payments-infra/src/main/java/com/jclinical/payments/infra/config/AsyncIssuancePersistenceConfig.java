package com.jclinical.payments.infra.config;

import com.jclinical.payments.domain.issuance.async.IssuanceJobStore;
import com.jclinical.payments.domain.issuance.async.IssuanceReceiptStore;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcIssuanceJobStore;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcIssuanceReceiptStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Stores persistentes de H3 disponibles incluso con intake/worker asíncronos apagados. */
@Configuration
public class AsyncIssuancePersistenceConfig {
    @Bean
    public IssuanceJobStore issuanceJobStore(JdbcTemplate jdbc) {
        return new JdbcIssuanceJobStore(jdbc);
    }

    @Bean
    public IssuanceReceiptStore issuanceReceiptStore(JdbcTemplate jdbc) {
        return new JdbcIssuanceReceiptStore(jdbc);
    }
}
