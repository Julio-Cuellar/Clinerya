package com.jclinical.billing.domain.stripe;

import java.util.Optional;
import java.util.UUID;

public interface SubscriptionRepositoryPort {

    Optional<SubscriptionRecord> findBySubscriptionId(String subscriptionId);

    Optional<SubscriptionRecord> findByClinicId(UUID clinicId);

    void save(SubscriptionRecord record);
}
