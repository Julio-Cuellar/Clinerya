package com.jclinical.notifications.domain.ports.in;

import com.jclinical.core.events.BillingEntitlementChangedEvent;
import com.jclinical.core.events.BillingPaymentFailedEvent;

/** Avisa a la clínica de los cambios de cobro de su suscripción de Clinerya. */
public interface NotifyBillingEventsUseCase {

    /**
     * Stripe no pudo cobrar la suscripción: avisa con la fecha límite de la gracia. Idempotente por factura.
     *
     * @throws IllegalArgumentException si el evento llega incompleto o con un plan desconocido
     */
    void onPaymentFailed(BillingPaymentFailedEvent event);

    /**
     * El plan de la clínica cambió: avisa de la primera activación, del pago recibido tras gracia o vencimiento,
     * de un cambio de plan y del vencimiento. No avisa de la entrada a gracia (ya la cubre el pago fallido) ni de
     * una renovación sin cambios.
     *
     * @throws IllegalArgumentException si el evento llega incompleto o con un plan o estado desconocidos
     */
    void onEntitlementChanged(BillingEntitlementChangedEvent event);
}
