package com.jclinical.billing.domain.stripe;

import java.util.Optional;

/** Consulta directa a Stripe del estado real de una suscripción. */
public interface SubscriptionStatePort {

    /** @return el estado actual, o vacío si Stripe ya no conoce la suscripción */
    Optional<RemoteSubscription> fetch(String subscriptionId);
}
