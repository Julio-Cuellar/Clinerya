package com.jclinical.collaboration.infra;

import com.jclinical.collaboration.domain.model.AccessLevel;
import com.jclinical.collaboration.domain.model.ExternalAccessGrant;
import com.jclinical.collaboration.domain.model.ExternalAccessStatus;
import com.jclinical.collaboration.domain.ports.out.PatientDirectoryPort;
import com.jclinical.collaboration.infra.adapters.out.crossmodule.CollaborationPatientDirectoryAdapter;
import com.jclinical.collaboration.infra.adapters.out.crossmodule.CollaborationStaffDirectoryAdapter;
import com.jclinical.collaboration.infra.adapters.out.crossmodule.CollaborationUserDirectoryAdapter;
import com.jclinical.collaboration.infra.config.CollaborationDomainConfig;
import com.jclinical.patients.domain.model.Patient;
import com.jclinical.patients.domain.ports.in.GetPatientUseCase;
import com.jclinical.staff.domain.ports.in.ManageClinicStaffUseCase;
import com.jclinical.users.domain.model.User;
import com.jclinical.users.domain.ports.out.UserRepositoryPort;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CollaborationConfigAndDirectoryAdaptersTest {

    @Test
    void mapsExternalGrantAndSupportsNullMapperInputs() {
        var mapper = new CollaborationDomainConfig().externalAccessGrantMapper();
        assertNull(mapper.toEntity(null));
        assertNull(mapper.toDomain(null));
        var grant = ExternalAccessGrant.builder().id(UUID.randomUUID()).sourceClinicId(UUID.randomUUID())
                .patientId(UUID.randomUUID()).invitedByStaffId(UUID.randomUUID()).externalUserId(UUID.randomUUID())
                .invitedEmail("expert@example.com").accessLevel(AccessLevel.FULL).status(ExternalAccessStatus.ACCEPTED).build();

        var entity = mapper.toEntity(grant);
        assertEquals("FULL", entity.getAccessLevel());
        assertEquals("ACCEPTED", entity.getStatus());
        var mapped = mapper.toDomain(entity);
        assertEquals(grant.getId(), mapped.getId());
        assertEquals(grant.getExternalUserId(), mapped.getExternalUserId());
        assertEquals(AccessLevel.FULL, mapped.getAccessLevel());
        assertEquals(ExternalAccessStatus.ACCEPTED, mapped.getStatus());
    }

    @Test
    void resolvesPatientsStaffAndUsersThroughTheirOwningModules() {
        UUID patientId = UUID.randomUUID();
        UUID clinicId = UUID.randomUUID();
        UUID otherClinicId = UUID.randomUUID();
        GetPatientUseCase getPatient = mock(GetPatientUseCase.class);
        Patient patient = Patient.builder().id(patientId).clinicId(clinicId).firstName(" Ada ")
                .lastNamePaterno("Lovelace").lastNameMaterno(null).build();
        when(getPatient.getPatientById(patientId)).thenReturn(Optional.of(patient));
        var patientAdapter = new CollaborationPatientDirectoryAdapter(getPatient);
        assertEquals(Optional.of(new PatientDirectoryPort.PatientSummary(patientId, clinicId, "Ada Lovelace")),
                patientAdapter.findPatient(patientId, clinicId));
        assertEquals(Optional.empty(), patientAdapter.findPatient(patientId, otherClinicId));
        when(getPatient.getPatientById(patientId)).thenReturn(Optional.empty());
        assertEquals(Optional.empty(), patientAdapter.findPatient(patientId, clinicId));

        ManageClinicStaffUseCase staffUseCase = mock(ManageClinicStaffUseCase.class);
        UUID userId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();
        when(staffUseCase.getActiveStaffByUserAndClinic(userId, clinicId)).thenReturn(Optional.of(
                new ManageClinicStaffUseCase.StaffSummary(staffId, clinicId, userId, null, "Dr. Ada")));
        when(staffUseCase.getActiveStaffByUserAndClinic(userId, otherClinicId)).thenReturn(Optional.empty());
        var staffAdapter = new CollaborationStaffDirectoryAdapter(staffUseCase);
        assertEquals(Optional.of(staffId), staffAdapter.findActiveStaffId(userId, clinicId));
        assertEquals(Optional.empty(), staffAdapter.findActiveStaffId(userId, otherClinicId));

        UserRepositoryPort userRepository = mock(UserRepositoryPort.class);
        User user = mock(User.class);
        when(user.getId()).thenReturn(userId);
        when(user.getEmail()).thenReturn("expert@example.com");
        when(user.getFullName()).thenReturn("Dr. Ada");
        when(userRepository.findByEmail("expert@example.com")).thenReturn(Optional.of(user));
        when(userRepository.findByEmail("missing@example.com")).thenReturn(Optional.empty());
        var userAdapter = new CollaborationUserDirectoryAdapter(userRepository);
        assertEquals(Optional.of(new com.jclinical.collaboration.domain.ports.out.UserDirectoryPort.UserSummary(
                userId, "expert@example.com", "Dr. Ada")), userAdapter.findByEmail("expert@example.com"));
        assertEquals(Optional.empty(), userAdapter.findByEmail("missing@example.com"));
    }
}
