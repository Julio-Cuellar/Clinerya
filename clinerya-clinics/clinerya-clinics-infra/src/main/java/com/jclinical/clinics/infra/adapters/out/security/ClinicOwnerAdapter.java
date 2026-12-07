package com.jclinical.clinics.infra.adapters.out.security;

import com.jclinical.clinics.domain.model.Clinic;
import com.jclinical.clinics.domain.ports.out.ClinicRepositoryPort;
import com.jclinical.core.plan.ClinicOwnerPort;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ClinicOwnerAdapter implements ClinicOwnerPort {

    private final ClinicRepositoryPort clinicRepository;

    @Override
    public Optional<UUID> findOwnerUserId(UUID clinicId) {
        return clinicRepository.findById(clinicId).map(Clinic::getOwnerUserId);
    }
}
