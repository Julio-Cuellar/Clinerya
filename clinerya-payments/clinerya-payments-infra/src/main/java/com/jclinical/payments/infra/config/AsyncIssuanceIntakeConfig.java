package com.jclinical.payments.infra.config;

import com.jclinical.payments.domain.issuance.async.AsyncIssuanceSettings;
import com.jclinical.payments.domain.issuance.async.IssuanceAcceptancePort;
import com.jclinical.payments.domain.issuance.async.IssuanceJobStore;
import com.jclinical.payments.infra.adapters.in.messaging.AsyncRequestResolvedListener;
import com.jclinical.payments.infra.adapters.in.messaging.AsyncRetryRequestedListener;
import com.jclinical.payments.infra.adapters.in.messaging.IntakeGate;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/** Cableado de listeners de aceptación, activo solo con el flag raíz de emisión async. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "app.payments.codi.async-issuance", name = "enabled", havingValue = "true")
public class AsyncIssuanceIntakeConfig {
    @Bean IntakeGate issuanceIntakeGate(RabbitListenerEndpointRegistry registry, IssuanceJobStore jobs,
                                       AsyncIssuanceSettings settings) {
        return new IntakeGate(registry, jobs, settings, Clock.systemUTC());
    }

    @Bean AsyncRequestResolvedListener asyncRequestResolvedListener(IssuanceAcceptancePort acceptance, IntakeGate gate) {
        return new AsyncRequestResolvedListener(acceptance, gate);
    }

    @Bean AsyncRetryRequestedListener asyncRetryRequestedListener(IssuanceAcceptancePort acceptance, IntakeGate gate) {
        return new AsyncRetryRequestedListener(acceptance, gate);
    }
}
