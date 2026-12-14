package com.jclinical.notifications.infra.adapters.in.messaging;

import com.jclinical.core.events.BillingPaymentFailedEvent;
import com.jclinical.notifications.domain.ports.in.NotifyBillingEventsUseCase;
import com.jclinical.notifications.infra.config.NotificationsRabbitConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * Recibe el pago fallido de una suscripción y avisa a la clínica. Un evento incompleto lanza una excepción: tras los
 * reintentos del contenedor pasa a {@code notifications.dlq} en vez de perderse.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class BillingPaymentFailedListener {

    private final NotifyBillingEventsUseCase notifyBillingEvents;

    @RabbitListener(queues = NotificationsRabbitConfig.PAYMENT_FAILED_QUEUE, containerFactory = "domainEventListenerContainerFactory")
    public void onBillingPaymentFailed(BillingPaymentFailedEvent event) {
        log.info(">>>> [NOTIFICATIONS] Pago fallido de suscripción: factura {}", event != null ? event.invoiceId() : null);
        notifyBillingEvents.onPaymentFailed(event);
    }
}
