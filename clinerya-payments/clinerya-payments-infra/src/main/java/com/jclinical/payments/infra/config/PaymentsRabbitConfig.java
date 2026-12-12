package com.jclinical.payments.infra.config;

import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.messaging.topology.EventQueues;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Colas de consumidor de Payments en {@code jclinical.domain.events}. Nacen con {@link EventQueues} (DLX
 * {@code jclinical.dlx}, clave de dead letter = la propia clave): las DLQ {@code payments.dlq} y
 * {@code domain.events.dlq} y sus bindings ya los declara {@code clinerya-messaging}
 * ({@code DomainEventsTopologyConfig}); aqui NO se declara otra DLQ para estas claves (duplicaria cada mensaje
 * muerto). Los nombres de cola son parte del contrato operativo: no se renombran sin migrar la cola
 * ({@code PRECONDITION_FAILED} si cambian los argumentos).
 */
@Configuration
public class PaymentsRabbitConfig {

    /** B11: consume {@code appointment.booking.failed} (productor: Automation A5). */
    public static final String BOOKING_FAILED_QUEUE = "payments.booking.failed";

    /**
     * B6: cola propia de Payments para {@code appointment.request.resolved} (Automation tiene la suya; cada consumidor
     * recibe su copia). Comparte con la de Automation la clave de dead letter, que es la clave del evento.
     */
    public static final String REQUEST_RESOLVED_QUEUE = "payments.request.resolved";

    /**
     * Cola de {@code payment.retry.requested} (B6b). El listener existe solo con la emision habilitada
     * ({@code app.payments.codi.issuance-enabled}); mientras tanto los mensajes se conservan en la cola. Siempre se
     * declara para que la clave tenga destino enlazado y {@code mandatory} no devuelva el evento.
     */
    public static final String RETRY_REQUESTED_QUEUE = "payments.retry.requested";

    @Bean
    public Queue paymentsBookingFailedQueue() {
        return EventQueues.consumerQueue(BOOKING_FAILED_QUEUE, DomainEventRoutingKeys.APPOINTMENT_BOOKING_FAILED);
    }

    @Bean
    public Binding paymentsBookingFailedBinding(Queue paymentsBookingFailedQueue, TopicExchange domainEventsExchange) {
        return EventQueues.bindToDomainEvents(paymentsBookingFailedQueue, domainEventsExchange,
                DomainEventRoutingKeys.APPOINTMENT_BOOKING_FAILED);
    }

    @Bean
    public Queue paymentsRequestResolvedQueue() {
        return EventQueues.consumerQueue(REQUEST_RESOLVED_QUEUE, DomainEventRoutingKeys.APPOINTMENT_REQUEST_RESOLVED);
    }

    @Bean
    public Binding paymentsRequestResolvedBinding(Queue paymentsRequestResolvedQueue, TopicExchange domainEventsExchange) {
        return EventQueues.bindToDomainEvents(paymentsRequestResolvedQueue, domainEventsExchange,
                DomainEventRoutingKeys.APPOINTMENT_REQUEST_RESOLVED);
    }

    /** B6b: ver {@link #RETRY_REQUESTED_QUEUE}. */
    @Bean
    public Queue paymentsRetryRequestedQueue() {
        return EventQueues.consumerQueue(RETRY_REQUESTED_QUEUE, DomainEventRoutingKeys.PAYMENT_RETRY_REQUESTED);
    }

    @Bean
    public Binding paymentsRetryRequestedBinding(Queue paymentsRetryRequestedQueue, TopicExchange domainEventsExchange) {
        return EventQueues.bindToDomainEvents(paymentsRetryRequestedQueue, domainEventsExchange,
                DomainEventRoutingKeys.PAYMENT_RETRY_REQUESTED);
    }
}
