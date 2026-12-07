package com.jclinical.billing.domain.ports.out;

import com.jclinical.billing.domain.model.ClinicEntitlement;
import java.util.Optional;
import java.util.UUID;

public interface ClinicEntitlementRepositoryPort {

    Optional<ClinicEntitlement> findByClinicId(UUID clinicId);

    ClinicEntitlement save(ClinicEntitlement entitlement);
}
