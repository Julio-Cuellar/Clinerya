package com.jclinical.notifications.infra.config;

import com.jclinical.core.events.BillingEntitlementChangedEvent;
import com.jclinical.core.events.BillingPaymentFailedEvent;
import com.jclinical.notifications.domain.ports.in.NotifyBillingEventsUseCase;
import com.jclinical.notifications.domain.service.BillingNotificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Cada aviso de cobro se publica dentro de una transacción. */
@Service
@Primary
@RequiredArgsConstructor
public class TransactionalNotifyBillingEventsUseCase implements NotifyBillingEventsUseCase {

    private final BillingNotificationService billingNotificationService;

    @Override
    @Transactional
    public void onPaymentFailed(BillingPaymentFailedEvent event) {
        billingNotificationService.onPaymentFailed(event);
    }

    @Override
    @Transactional
    public void onEntitlementChanged(BillingEntitlementChangedEvent event) {
        billingNotificationService.onEntitlementChanged(event);
    }
}
