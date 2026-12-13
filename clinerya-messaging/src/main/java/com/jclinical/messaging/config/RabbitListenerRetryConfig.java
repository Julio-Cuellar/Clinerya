package com.jclinical.messaging.config;

import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.retry.RepublishMessageRecoverer;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.retry.interceptor.RetryOperationsInterceptor;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.retry.backoff.ExponentialBackOffPolicy;
import org.springframework.retry.policy.SimpleRetryPolicy;

/**
 * Política de reintentos para los @RabbitListener del proyecto: 3 intentos con backoff
 * exponencial (5s, 30s, ~2min), y tras agotarlos el mensaje se re-publica en el exchange
 * de dead letters (jclinical.dlx) en vez de perderse.
 *
 * <p>Revisión B15: la republicación a la DLX ya no es "dispara y olvida". {@link ConfirmedDeadLetterRecoverer}
 * espera el confirm y verifica que no hubo return; si falla, relanza para que el mensaje vuelva a su cola
 * (nunca se da por procesado sin estar en la DLQ). Las colas de consumidor deben declarar además
 * {@code x-dead-letter-exchange} (ver {@code EventQueues}) para que los rechazos directos tampoco se pierdan.
 * T_entrega del plan (I12): 3 intentos con backoff 5 s y 30 s ≈ 35 s, sin cambios.
 */
@Configuration
public class RabbitListenerRetryConfig {

    @Bean
    public RetryOperationsInterceptor domainEventRetryInterceptor(RabbitTemplate rabbitTemplate) {
        RetryTemplate retryTemplate = new RetryTemplate();

        SimpleRetryPolicy retryPolicy = new SimpleRetryPolicy();
        retryPolicy.setMaxAttempts(3);
        retryTemplate.setRetryPolicy(retryPolicy);

        ExponentialBackOffPolicy backOffPolicy = new ExponentialBackOffPolicy();
        backOffPolicy.setInitialInterval(5000L);
        backOffPolicy.setMultiplier(6.0);
        backOffPolicy.setMaxInterval(120000L);
        retryTemplate.setBackOffPolicy(backOffPolicy);

        return org.springframework.amqp.rabbit.config.RetryInterceptorBuilder.stateless()
                .retryOperations(retryTemplate)
                .recoverer(deadLetterRecoverer(rabbitTemplate))
                .build();
    }

    /**
     * Re-publica el mensaje agotado en {@code jclinical.dlx} esperando el confirm (B15): si el broker no lo
     * confirma o lo devuelve por falta de ruta, el mensaje vuelve a su cola en vez de perderse. El exchange es
     * {@code direct} y las colas de errores se enlazan con la clave de ruteo original del evento.
     */
    public static RepublishMessageRecoverer deadLetterRecoverer(RabbitTemplate rabbitTemplate) {
        RepublishMessageRecoverer recoverer = new ConfirmedDeadLetterRecoverer(
                rabbitTemplate, com.jclinical.core.events.DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE,
                java.time.Duration.ofSeconds(3));
        // Por defecto antepone "error." a la clave; en un exchange direct eso no coincide con ningun binding y el
        // mensaje se descarta sin avisar.
        recoverer.setErrorRoutingKeyPrefix("");
        return recoverer;
    }

    @Bean
    public SimpleRabbitListenerContainerFactory domainEventListenerContainerFactory(
            ConnectionFactory connectionFactory,
            Jackson2JsonMessageConverter converter,
            RetryOperationsInterceptor domainEventRetryInterceptor) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setMessageConverter(converter);
        factory.setAdviceChain(domainEventRetryInterceptor);
        factory.setDefaultRequeueRejected(false);
        return factory;
    }
}
