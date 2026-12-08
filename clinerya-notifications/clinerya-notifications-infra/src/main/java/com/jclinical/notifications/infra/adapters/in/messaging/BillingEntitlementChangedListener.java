package com.jclinical.notifications.infra.adapters.in.messaging;

import com.jclinical.core.events.BillingEntitlementChangedEvent;
import com.jclinical.notifications.domain.ports.in.NotifyBillingEventsUseCase;
import com.jclinical.notifications.infra.config.NotificationsRabbitConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * Recibe el cambio de plan de una clínica y, según el cambio, avisa. Un evento incompleto o con un estado
 * desconocido lanza una excepción: tras los reintentos del contenedor pasa a {@code notifications.dlq}.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class BillingEntitlementChangedListener {

    private final NotifyBillingEventsUseCase notifyBillingEvents;

    @RabbitListener(queues = NotificationsRabbitConfig.ENTITLEMENT_CHANGED_QUEUE, containerFactory = "domainEventListenerContainerFactory")
    public void onBillingEntitlementChanged(BillingEntitlementChangedEvent event) {
        log.info(">>>> [NOTIFICATIONS] Cambio de plan: clínica {}", event != null ? event.clinicId() : null);
        notifyBillingEvents.onEntitlementChanged(event);
    }
}
