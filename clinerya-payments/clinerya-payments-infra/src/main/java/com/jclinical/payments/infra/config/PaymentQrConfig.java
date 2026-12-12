package com.jclinical.payments.infra.config;

import com.jclinical.core.payments.PaymentQrPort;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcPaymentQrReader;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Publica el puerto de lectura {@link PaymentQrPort} (contrato de {@code clinerya-core}) que Automation usa al procesar
 * {@code payment.codi.issued} para entregar el QR al paciente (A4b). Es de solo lectura y no depende de
 * {@code app.payments.codi.issuance-enabled}: con la emision apagada no hay intents {@code ISSUED} y devuelve vacio.
 */
@Configuration
public class PaymentQrConfig {

    @Bean
    public PaymentQrPort paymentQrPort(JdbcTemplate jdbc) {
        return new JdbcPaymentQrReader(jdbc);
    }
}
