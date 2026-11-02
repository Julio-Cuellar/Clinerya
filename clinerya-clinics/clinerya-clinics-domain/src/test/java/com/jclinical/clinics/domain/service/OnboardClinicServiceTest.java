package com.jclinical.clinics.domain.service;

import com.jclinical.clinics.domain.model.Clinic;
import com.jclinical.clinics.domain.ports.out.ClinicRepositoryPort;
import com.jclinical.core.domain.ClinicSpecialty;
import com.jclinical.staff.domain.model.ClinicStaff;
import com.jclinical.staff.domain.model.DoctorCredentialStatus;
import com.jclinical.staff.domain.model.DoctorProfile;
import com.jclinical.staff.domain.model.StaffRole;
import com.jclinical.staff.domain.ports.out.ClinicStaffRepositoryPort;
import com.jclinical.staff.domain.ports.out.DoctorProfileRepositoryPort;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OnboardClinicServiceTest {

    @Mock
    private ClinicRepositoryPort clinicRepository;
    @Mock
    private ClinicStaffRepositoryPort clinicStaffRepository;
    @Mock
    private DoctorProfileRepositoryPort doctorProfileRepository;

    @InjectMocks
    private OnboardClinicService service;

    private final UUID ownerId = UUID.randomUUID();

    @Test
    void createPendingClinicBuildsInactiveClinicStaffAndDoctorProfile() {
        service.createPendingClinic(ownerId, "ana@clinerya.test", "Ana Perez", "Clinica Sol");

        ArgumentCaptor<Clinic> clinicCaptor = ArgumentCaptor.forClass(Clinic.class);
        ArgumentCaptor<ClinicStaff> staffCaptor = ArgumentCaptor.forClass(ClinicStaff.class);
        ArgumentCaptor<DoctorProfile> profileCaptor = ArgumentCaptor.forClass(DoctorProfile.class);
        verify(clinicRepository).save(clinicCaptor.capture());
        verify(clinicStaffRepository).save(staffCaptor.capture());
        verify(doctorProfileRepository).save(profileCaptor.capture());
        Clinic clinic = clinicCaptor.getValue();
        ClinicStaff staff = staffCaptor.getValue();
        DoctorProfile profile = profileCaptor.getValue();

        assertEquals(ownerId, clinic.getOwnerUserId());
        assertEquals("Clinica Sol", clinic.getName());
        assertEquals("ana@clinerya.test", clinic.getEmail());
        assertEquals("America/Mexico_City", clinic.getTimezone());
        assertEquals(ClinicSpecialty.SIN_CONFIGURAR, clinic.getSpecialty());
        assertFalse(clinic.isActive());

        assertEquals(clinic.getId(), staff.getClinicId());
        assertEquals(ownerId, staff.getUserId());
        assertEquals(StaffRole.CLINIC_ADMIN, staff.getRole());
        assertFalse(staff.isActive());
        assertNotNull(staff.getHireDate());

        assertEquals(clinic.getId(), profile.getClinicId());
        assertEquals(staff.getId(), profile.getClinicStaffId());
        assertEquals(DoctorCredentialStatus.EN_TRAMITE, profile.getCredentialStatus());
    }

    @Test
    void createPendingClinicAssignsTheOwnerStaffAsLegalRepresentative() {
        service.createPendingClinic(ownerId, "ana@clinerya.test", "Ana Perez", "Clinica Sol");

        ArgumentCaptor<Clinic> clinicCaptor = ArgumentCaptor.forClass(Clinic.class);
        ArgumentCaptor<ClinicStaff> staffCaptor = ArgumentCaptor.forClass(ClinicStaff.class);
        verify(clinicRepository).save(clinicCaptor.capture());
        verify(clinicStaffRepository).save(staffCaptor.capture());

        assertEquals(staffCaptor.getValue().getId(), clinicCaptor.getValue().getLegalRepresentativeStaffId());
    }

    @Test
    void activateClinicDoesNothingWhenOwnerHasNoClinics() {
        when(clinicRepository.findByOwnerUserId(ownerId)).thenReturn(List.of());

        service.activateClinic(ownerId);

        verify(clinicRepository, never()).save(any());
        verifyNoInteractions(clinicStaffRepository);
    }

    @Test
    void activateClinicActivatesClinicAndItsOwnerStaff() {
        Clinic clinic = Clinic.builder().id(UUID.randomUUID()).ownerUserId(ownerId).active(false).build();
        ClinicStaff staff = ClinicStaff.builder().id(UUID.randomUUID()).clinicId(clinic.getId()).userId(ownerId)
                .active(false).build();
        when(clinicRepository.findByOwnerUserId(ownerId)).thenReturn(List.of(clinic));
        when(clinicStaffRepository.findByClinicIdAndUserId(clinic.getId(), ownerId)).thenReturn(Optional.of(staff));

        service.activateClinic(ownerId);

        assertTrue(clinic.isActive());
        assertTrue(staff.isActive());
        verify(clinicRepository).save(clinic);
        verify(clinicStaffRepository).save(staff);
    }

    @Test
    void activateClinicSkipsClinicsThatAreAlreadyActive() {
        Clinic active = Clinic.builder().id(UUID.randomUUID()).ownerUserId(ownerId).active(true).build();
        when(clinicRepository.findByOwnerUserId(ownerId)).thenReturn(List.of(active));

        service.activateClinic(ownerId);

        verify(clinicRepository, never()).save(any());
        verifyNoInteractions(clinicStaffRepository);
    }

    @Test
    void activateClinicDoesNotRewriteStaffThatIsAlreadyActive() {
        Clinic clinic = Clinic.builder().id(UUID.randomUUID()).ownerUserId(ownerId).active(false).build();
        ClinicStaff staff = ClinicStaff.builder().id(UUID.randomUUID()).clinicId(clinic.getId()).userId(ownerId)
                .active(true).build();
        when(clinicRepository.findByOwnerUserId(ownerId)).thenReturn(List.of(clinic));
        when(clinicStaffRepository.findByClinicIdAndUserId(clinic.getId(), ownerId)).thenReturn(Optional.of(staff));

        service.activateClinic(ownerId);

        verify(clinicRepository).save(clinic);
        verify(clinicStaffRepository, never()).save(any());
    }

    @Test
    void activateClinicStillActivatesClinicWhenOwnerStaffIsMissing() {
        Clinic clinic = Clinic.builder().id(UUID.randomUUID()).ownerUserId(ownerId).active(false).build();
        when(clinicRepository.findByOwnerUserId(ownerId)).thenReturn(List.of(clinic));
        when(clinicStaffRepository.findByClinicIdAndUserId(clinic.getId(), ownerId)).thenReturn(Optional.empty());

        service.activateClinic(ownerId);

        assertTrue(clinic.isActive());
        verify(clinicRepository).save(clinic);
        verify(clinicStaffRepository, never()).save(any());
    }
}
