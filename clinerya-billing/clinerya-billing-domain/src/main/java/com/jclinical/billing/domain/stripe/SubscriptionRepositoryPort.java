package com.jclinical.billing.domain.stripe;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Puerto de persistencia del vínculo entre cada suscripción de Stripe y su clínica ({@code billing.stripe_subscriptions}). */
public interface SubscriptionRepositoryPort {

    Optional<SubscriptionRecord> findBySubscriptionId(String subscriptionId);

    /**
     * Suscripción de la clínica, o vacío si nunca tuvo ninguna. Que exista un registro es lo que decide
     * que la clínica ya no tiene derecho a la prueba de 14 días.
     */
    Optional<SubscriptionRecord> findByClinicId(UUID clinicId);

    /** Suscripciones cuya gracia terminó en {@code now} o antes. */
    List<SubscriptionRecord> findGraceExpiredBy(Instant now);

    List<SubscriptionRecord> findAll();

    void save(SubscriptionRecord record);
}
