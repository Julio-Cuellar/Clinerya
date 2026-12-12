package com.jclinical.payments.infra.config;

import com.jclinical.core.payments.PaymentQrPort;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcPaymentQrReader;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.mockito.Mockito.mock;

/** A4b: Payments publica el puerto de lectura del QR de {@code clinerya-core} sin depender de la emision (opt-in). */
class PaymentQrConfigTest {

    @Test
    void publishesTheCorePortBackedByTheJdbcReader() {
        PaymentQrPort port = new PaymentQrConfig().paymentQrPort(mock(JdbcTemplate.class));

        assertInstanceOf(JdbcPaymentQrReader.class, port);
    }
}
