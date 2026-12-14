package com.jclinical.billing.infra.adapters.out.persistence;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Repositorio Spring Data de {@link EntitlementAuditEntity}; lo usa {@link SqlEntitlementAuditAdapter}. */
public interface SpringDataEntitlementAuditRepository extends JpaRepository<EntitlementAuditEntity, UUID> {
}
