package com.jclinical.automation.infra.config;

import com.jclinical.automation.domain.ports.out.AppointmentRequestRepositoryPort;
import com.jclinical.automation.infra.adapters.out.crossmodule.PaymentRequestContactAdapter;
import com.jclinical.core.payments.PaymentRequestContactPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Publica el puerto de lectura {@link PaymentRequestContactPort} (contrato de {@code clinerya-core}) que Payments usa
 * para obtener el paciente de una solicitud con anticipo sin que el evento lo lleve (I9).
 */
@Configuration
public class AutomationPaymentContactConfig {

    @Bean
    public PaymentRequestContactPort paymentRequestContactPort(AppointmentRequestRepositoryPort requests) {
        return new PaymentRequestContactAdapter(requests);
    }
}
