package com.jclinical.billing.domain.stripe;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SubscriptionRepositoryPort {

    Optional<SubscriptionRecord> findBySubscriptionId(String subscriptionId);

    Optional<SubscriptionRecord> findByClinicId(UUID clinicId);

    /** Suscripciones cuya gracia terminó en {@code now} o antes. */
    List<SubscriptionRecord> findGraceExpiredBy(Instant now);

    List<SubscriptionRecord> findAll();

    void save(SubscriptionRecord record);
}
