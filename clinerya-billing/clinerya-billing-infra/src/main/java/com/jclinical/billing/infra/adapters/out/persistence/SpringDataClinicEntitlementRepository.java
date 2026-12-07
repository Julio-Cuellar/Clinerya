package com.jclinical.billing.infra.adapters.out.persistence;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SpringDataClinicEntitlementRepository extends JpaRepository<ClinicEntitlementEntity, UUID> {
}
