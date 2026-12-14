package com.jclinical.billing.infra.adapters.out.persistence;

import com.jclinical.billing.domain.model.ClinicEntitlement;
import com.jclinical.billing.domain.ports.out.ClinicEntitlementRepositoryPort;
import com.jclinical.core.plan.ClinicPlanCode;
import com.jclinical.core.plan.PlanStatus;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** Adaptador del puerto {@link ClinicEntitlementRepositoryPort} sobre {@code billing.clinic_entitlements}. */
@Repository
@RequiredArgsConstructor
public class SqlClinicEntitlementRepository implements ClinicEntitlementRepositoryPort {

    private final SpringDataClinicEntitlementRepository springRepository;

    @Override
    public Optional<ClinicEntitlement> findByClinicId(UUID clinicId) {
        return springRepository.findById(clinicId).map(SqlClinicEntitlementRepository::toDomain);
    }

    @Override
    public ClinicEntitlement save(ClinicEntitlement entitlement) {
        ClinicEntitlementEntity entity = springRepository.findById(entitlement.clinicId())
                .orElseGet(ClinicEntitlementEntity::new);
        entity.setClinicId(entitlement.clinicId());
        entity.setPlanCode(entitlement.planCode().name());
        entity.setStatus(entitlement.status().name());
        entity.setExtraUsers(entitlement.extraUsers());
        entity.setExtraStorageBytes(entitlement.extraStorageBytes());
        return toDomain(springRepository.save(entity));
    }

    private static ClinicEntitlement toDomain(ClinicEntitlementEntity entity) {
        return new ClinicEntitlement(
                entity.getClinicId(),
                ClinicPlanCode.valueOf(entity.getPlanCode()),
                PlanStatus.valueOf(entity.getStatus()),
                entity.getExtraUsers(),
                entity.getExtraStorageBytes());
    }
}
