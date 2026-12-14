package com.jclinical.billing.domain.ports.out;

import com.jclinical.billing.domain.model.ClinicEntitlement;
import java.util.Optional;
import java.util.UUID;

/** Puerto de persistencia del plan vigente de cada clínica ({@code billing.clinic_entitlements}). */
public interface ClinicEntitlementRepositoryPort {

    Optional<ClinicEntitlement> findByClinicId(UUID clinicId);

    ClinicEntitlement save(ClinicEntitlement entitlement);
}
