package com.jclinical.automation.infra.adapters.in.messaging;

import com.jclinical.automation.domain.ports.in.HandlePaymentEventsUseCase;
import com.jclinical.automation.infra.config.AutomationRabbitConfig;
import com.jclinical.core.events.PaymentCodiConfirmedEvent;
import com.jclinical.core.events.PaymentCodiFailedEvent;
import com.jclinical.core.events.PaymentCodiIssuedEvent;
import com.jclinical.core.events.PaymentCodiQueuedEvent;
import com.jclinical.core.events.PaymentCodiSuspendedEvent;
import com.jclinical.core.events.PaymentRetryRejectedEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * Listeners de los eventos de pago de Payments. Solo delegan en el manejador transaccional: una TX local por evento y el
 * ACK de Rabbit ocurre despues del commit (N-10). No registran el cuerpo del evento (I9): solo el nombre del evento.
 * Tras los reintentos del contenedor el mensaje pasa al DLX y queda en {@code payments.dlq}.
 */
@Component
@Slf4j
public class PaymentEventListeners {

    private final HandlePaymentEventsUseCase payments;

    public PaymentEventListeners(HandlePaymentEventsUseCase payments) {
        this.payments = payments;
    }

    @RabbitListener(queues = AutomationRabbitConfig.PAYMENT_ISSUED_QUEUE, containerFactory = "domainEventListenerContainerFactory")
    public void onIssued(PaymentCodiIssuedEvent event) {
        log.debug("payment.codi.issued recibido");
        payments.onIssued(event);
    }

    @RabbitListener(queues = AutomationRabbitConfig.PAYMENT_QUEUED_QUEUE, containerFactory = "domainEventListenerContainerFactory")
    public void onQueued(PaymentCodiQueuedEvent event) {
        log.debug("payment.codi.queued recibido");
        payments.onQueued(event);
    }

    @RabbitListener(queues = AutomationRabbitConfig.PAYMENT_SUSPENDED_QUEUE, containerFactory = "domainEventListenerContainerFactory")
    public void onSuspended(PaymentCodiSuspendedEvent event) {
        log.debug("payment.codi.suspended recibido");
        payments.onSuspended(event);
    }

    @RabbitListener(queues = AutomationRabbitConfig.PAYMENT_FAILED_QUEUE, containerFactory = "domainEventListenerContainerFactory")
    public void onFailed(PaymentCodiFailedEvent event) {
        log.debug("payment.codi.failed recibido");
        payments.onFailed(event);
    }

    @RabbitListener(queues = AutomationRabbitConfig.PAYMENT_RETRY_REJECTED_QUEUE, containerFactory = "domainEventListenerContainerFactory")
    public void onRetryRejected(PaymentRetryRejectedEvent event) {
        log.debug("payment.retry.rejected recibido");
        payments.onRetryRejected(event);
    }

    /** A5: el pago se convierte en cita (o en {@code appointment.booking.failed}) en una sola TX local. */
    @RabbitListener(queues = AutomationRabbitConfig.PAYMENT_CONFIRMED_QUEUE, containerFactory = "domainEventListenerContainerFactory")
    public void onConfirmed(PaymentCodiConfirmedEvent event) {
        log.debug("payment.codi.confirmed recibido");
        payments.onConfirmed(event);
    }
}
