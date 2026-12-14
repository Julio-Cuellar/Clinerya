package com.jclinical.billing.infra.adapters.out.persistence;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Repositorio Spring Data de {@link ClinicEntitlementEntity}; lo envuelve {@link SqlClinicEntitlementRepository}. */
public interface SpringDataClinicEntitlementRepository extends JpaRepository<ClinicEntitlementEntity, UUID> {
}
