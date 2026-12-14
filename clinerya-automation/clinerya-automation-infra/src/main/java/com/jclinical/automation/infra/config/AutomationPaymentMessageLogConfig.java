package com.jclinical.automation.infra.config;

import com.jclinical.automation.infra.adapters.out.crossmodule.PaymentMessageLogAdapter;
import com.jclinical.core.payments.PaymentMessageLogPort;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Publica el puerto de consulta de entrega que Payments usa en la linea de tiempo. */
@Configuration
public class AutomationPaymentMessageLogConfig {

    @Bean
    public PaymentMessageLogPort paymentMessageLogPort(JdbcTemplate jdbcTemplate, Clock clock) {
        return new PaymentMessageLogAdapter(jdbcTemplate, clock);
    }
}
