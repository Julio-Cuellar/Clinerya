package com.jclinical.billing.infra.adapters.out.persistence;

import com.jclinical.billing.domain.model.EntitlementAuditEntry;
import com.jclinical.billing.domain.ports.out.EntitlementAuditPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** Adaptador del puerto {@link EntitlementAuditPort}: agrega una fila a {@code billing.entitlement_audit} por cambio. */
@Repository
@RequiredArgsConstructor
public class SqlEntitlementAuditAdapter implements EntitlementAuditPort {

    private final SpringDataEntitlementAuditRepository springRepository;

    @Override
    public void record(EntitlementAuditEntry entry) {
        EntitlementAuditEntity entity = new EntitlementAuditEntity();
        entity.setClinicId(entry.clinicId());
        entity.setFromPlan(entry.fromPlan() == null ? null : entry.fromPlan().name());
        entity.setFromStatus(entry.fromStatus() == null ? null : entry.fromStatus().name());
        entity.setToPlan(entry.toPlan().name());
        entity.setToStatus(entry.toStatus().name());
        entity.setExtraUsers(entry.extraUsers());
        entity.setExtraStorageBytes(entry.extraStorageBytes());
        entity.setActorUserId(entry.actorUserId());
        entity.setReason(entry.reason());
        entity.setOccurredAt(entry.occurredAt());
        springRepository.save(entity);
    }
}
