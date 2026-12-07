package com.jclinical.clinics.infra.adapters.out.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.jclinical.clinics.domain.model.Clinic;
import com.jclinical.clinics.domain.ports.out.ClinicRepositoryPort;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ClinicOwnerAdapterTest {

    private final ClinicRepositoryPort repository = mock(ClinicRepositoryPort.class);
    private final ClinicOwnerAdapter adapter = new ClinicOwnerAdapter(repository);

    @Test
    void returnsTheOwnerOfTheClinic() {
        UUID clinicId = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        Clinic clinic = mock(Clinic.class);
        when(clinic.getOwnerUserId()).thenReturn(owner);
        when(repository.findById(clinicId)).thenReturn(Optional.of(clinic));

        assertEquals(owner, adapter.findOwnerUserId(clinicId).orElseThrow());
    }

    @Test
    void returnsEmptyForUnknownClinic() {
        UUID clinicId = UUID.randomUUID();
        when(repository.findById(clinicId)).thenReturn(Optional.empty());

        assertTrue(adapter.findOwnerUserId(clinicId).isEmpty());
    }
}
