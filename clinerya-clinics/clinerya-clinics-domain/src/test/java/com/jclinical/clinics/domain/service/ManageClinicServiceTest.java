package com.jclinical.clinics.domain.service;

import com.jclinical.clinics.domain.model.Clinic;
import com.jclinical.clinics.domain.model.ResponsibleDoctorSetup;
import com.jclinical.clinics.domain.ports.in.GetClinicSettingsUseCase.ClinicSettings;
import com.jclinical.clinics.domain.ports.out.ClinicRepositoryPort;
import com.jclinical.core.domain.ClinicSpecialty;
import com.jclinical.core.security.StaffPermissionCheckerPort;
import com.jclinical.staff.domain.model.ClinicStaff;
import com.jclinical.staff.domain.model.DoctorCredentialStatus;
import com.jclinical.staff.domain.model.DoctorProfile;
import com.jclinical.staff.domain.model.StaffRole;
import com.jclinical.staff.domain.ports.out.ClinicStaffRepositoryPort;
import com.jclinical.staff.domain.ports.out.DoctorProfileRepositoryPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ManageClinicServiceTest {

    @Mock private ClinicRepositoryPort clinicRepository;
    @Mock private ClinicStaffRepositoryPort clinicStaffRepository;
    @Mock private DoctorProfileRepositoryPort doctorProfileRepository;
    @Mock private StaffPermissionCheckerPort permissionChecker;

    private ManageClinicService service;

    private final UUID ownerId = UUID.randomUUID();
    private final UUID clinicId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = new ManageClinicService(clinicRepository, clinicStaffRepository, doctorProfileRepository,
                permissionChecker, null);
    }

    private Clinic clinic() {
        return Clinic.builder().id(clinicId).ownerUserId(ownerId).name("Clinica Sol").legalName("Sol SA")
                .rfc("SOL010101AAA").phone("555").email("sol@clinerya.test").timezone("America/Mexico_City")
                .build();
    }

    // ---------- createClinic ----------

    @Test
    void createClinicRequiresName() {
        assertThrows(IllegalArgumentException.class, () -> service.createClinic(ownerId, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null));
        assertThrows(IllegalArgumentException.class, () -> service.createClinic(ownerId, "   ", null, null,
                null, null, null, null, null, null, null, null, null, null, null));

        verify(clinicRepository, never()).save(any());
    }

    @Test
    void createClinicTrimsFieldsAndCreatesActiveClinicWithAdminAndDoctorProfile() {
        Clinic created = service.createClinic(ownerId, "  Clinica Sol ", " sol@clinerya.test ", " America/Monterrey ",
                " Sol SA ", " SOL010101AAA ", " 601 ", " Calle 1 ", " Centro ", " Monterrey ", " NL ", " 64000 ",
                " 555 ", " COF-1 ", ownerIsResponsible(" Dr. Perez ", " 1234567 "));

        assertEquals("Clinica Sol", created.getName());
        assertEquals("sol@clinerya.test", created.getEmail());
        assertEquals("America/Monterrey", created.getTimezone());
        assertEquals("Sol SA", created.getLegalName());
        assertEquals("SOL010101AAA", created.getRfc());
        assertEquals("601", created.getTaxRegimeCode());
        assertEquals("Calle 1", created.getAddressStreet());
        assertEquals("Centro", created.getAddressColonia());
        assertEquals("Monterrey", created.getAddressMunicipality());
        assertEquals("NL", created.getAddressState());
        assertEquals("64000", created.getAddressZip());
        assertEquals("555", created.getPhone());
        assertEquals("COF-1", created.getCofeprisPermitNumber());
        assertEquals("Dr. Perez", created.getResponsibleDoctorName());
        assertEquals("1234567", created.getResponsibleDoctorProfessionalLicense());
        assertEquals(ClinicSpecialty.SIN_CONFIGURAR, created.getSpecialty());
        assertTrue(created.isActive());
        assertEquals(ownerId, created.getOwnerUserId());

        ArgumentCaptor<ClinicStaff> staffCaptor = ArgumentCaptor.forClass(ClinicStaff.class);
        ArgumentCaptor<DoctorProfile> profileCaptor = ArgumentCaptor.forClass(DoctorProfile.class);
        verify(clinicRepository).save(created);
        verify(clinicStaffRepository).save(staffCaptor.capture());
        verify(doctorProfileRepository).save(profileCaptor.capture());
        ClinicStaff staff = staffCaptor.getValue();
        assertEquals(StaffRole.CLINIC_ADMIN, staff.getRole());
        assertTrue(staff.isActive());
        assertEquals(ownerId, staff.getUserId());
        assertEquals(created.getId(), staff.getClinicId());
        assertEquals(staff.getId(), created.getLegalRepresentativeStaffId());
        assertEquals(staff.getId(), profileCaptor.getValue().getClinicStaffId());
        assertEquals(DoctorCredentialStatus.EN_TRAMITE, profileCaptor.getValue().getCredentialStatus());
    }

    @Test
    void createClinicUsesDefaultTimezoneAndLeavesOptionalFieldsEmpty() {
        Clinic created = service.createClinic(ownerId, "Clinica Sol", null, null,
                null, null, null, null, null, null, null, null, null, null,
                ownerIsResponsible("Dr. Perez", "1234567"));

        assertEquals("America/Mexico_City", created.getTimezone());
        assertNull(created.getEmail());
        assertNull(created.getRfc());
        assertEquals("Dr. Perez", created.getResponsibleDoctorName());
    }

    /** El titular es el medico responsable: atiende pacientes con la cedula del responsable. */
    private static ResponsibleDoctorSetup ownerIsResponsible(String name, String cedula) {
        return new ResponsibleDoctorSetup(true, name, cedula, null, null);
    }

    // ---------- updateClinic ----------

    @Test
    void updateClinicFailsWhenClinicDoesNotExist() {
        when(clinicRepository.findById(clinicId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> update(null, null));
    }

    @Test
    void updateClinicRejectsUserWhoIsNotTheOwner() {
        when(clinicRepository.findById(clinicId)).thenReturn(Optional.of(clinic()));

        assertThrows(IllegalStateException.class, () -> service.updateClinic(UUID.randomUUID(), clinicId, "Nuevo",
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null));

        verify(clinicRepository, never()).save(any());
    }

    @Test
    void updateClinicKeepsCurrentValuesForNullFieldsAndIgnoresBlankName() {
        Clinic existing = clinic();
        when(clinicRepository.findById(clinicId)).thenReturn(Optional.of(existing));
        when(clinicRepository.save(existing)).thenReturn(existing);

        Clinic updated = update("   ", null);

        assertEquals("Clinica Sol", updated.getName());
        assertEquals("Sol SA", updated.getLegalName());
        assertEquals("SOL010101AAA", updated.getRfc());
        assertEquals("555", updated.getPhone());
        assertEquals("sol@clinerya.test", updated.getEmail());
        assertEquals("America/Mexico_City", updated.getTimezone());
        assertNotNull(updated.getUpdatedAt());
    }

    @Test
    void updateClinicReplacesAndTrimsProvidedFields() {
        Clinic existing = clinic();
        when(clinicRepository.findById(clinicId)).thenReturn(Optional.of(existing));
        when(clinicRepository.save(existing)).thenReturn(existing);

        Clinic updated = service.updateClinic(ownerId, clinicId, " Nueva ", " Legal ", " RFC1 ", " 612 ", " C1 ",
                " Col ", " Mun ", " Edo ", " 01000 ", " 777 ", " nuevo@clinerya.test ", " logo.png ",
                " America/Tijuana ", " https://aviso.test ", " COF-2 ", " Dra. Lopez ", " CED-1 ", 5);

        assertEquals("Nueva", updated.getName());
        assertEquals("Legal", updated.getLegalName());
        assertEquals("RFC1", updated.getRfc());
        assertEquals("612", updated.getTaxRegimeCode());
        assertEquals("C1", updated.getAddressStreet());
        assertEquals("Col", updated.getAddressColonia());
        assertEquals("Mun", updated.getAddressMunicipality());
        assertEquals("Edo", updated.getAddressState());
        assertEquals("01000", updated.getAddressZip());
        assertEquals("777", updated.getPhone());
        assertEquals("nuevo@clinerya.test", updated.getEmail());
        assertEquals("logo.png", updated.getLogoUrl());
        assertEquals("America/Tijuana", updated.getTimezone());
        assertEquals("https://aviso.test", updated.getPrivacyNoticeUrl());
        assertEquals("COF-2", updated.getCofeprisPermitNumber());
        assertEquals("Dra. Lopez", updated.getResponsibleDoctorName());
        assertEquals("CED-1", updated.getResponsibleDoctorProfessionalLicense());
        assertEquals(5, updated.getMaterialReservationLeadDays());
    }

    @Test
    void updateClinicRejectsNegativeMaterialLeadDays() {
        when(clinicRepository.findById(clinicId)).thenReturn(Optional.of(clinic()));

        assertThrows(IllegalArgumentException.class, () -> update(null, -1));

        verify(clinicRepository, never()).save(any());
    }

    @Test
    void updateClinicAcceptsZeroMaterialLeadDays() {
        Clinic existing = clinic();
        when(clinicRepository.findById(clinicId)).thenReturn(Optional.of(existing));
        when(clinicRepository.save(existing)).thenReturn(existing);

        assertEquals(0, update(null, 0).getMaterialReservationLeadDays());
    }

    // ---------- updateSpecialty (ramas no cubiertas por el test de especialidad) ----------

    @Test
    void updateSpecialtyFailsWhenClinicDoesNotExist() {
        when(clinicRepository.findById(clinicId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class,
                () -> service.updateSpecialty(ownerId, clinicId, ClinicSpecialty.NUTRICION));
    }

    // ---------- getClinic ----------

    @Test
    void getClinicFailsWhenClinicDoesNotExist() {
        when(clinicRepository.findById(clinicId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> service.getClinic(ownerId, clinicId));
    }

    @Test
    void getClinicReturnsClinicToItsOwner() {
        Clinic existing = clinic();
        when(clinicRepository.findById(clinicId)).thenReturn(Optional.of(existing));
        when(clinicStaffRepository.findByClinicIdAndUserId(clinicId, ownerId)).thenReturn(Optional.empty());

        assertSame(existing, service.getClinic(ownerId, clinicId));
    }

    @Test
    void getClinicReturnsClinicToActiveStaff() {
        Clinic existing = clinic();
        UUID staffUserId = UUID.randomUUID();
        when(clinicRepository.findById(clinicId)).thenReturn(Optional.of(existing));
        when(clinicStaffRepository.findByClinicIdAndUserId(clinicId, staffUserId))
                .thenReturn(Optional.of(ClinicStaff.builder().active(true).build()));

        assertSame(existing, service.getClinic(staffUserId, clinicId));
    }

    @Test
    void getClinicRejectsInactiveStaffAndOutsiders() {
        UUID inactiveUser = UUID.randomUUID();
        UUID outsider = UUID.randomUUID();
        when(clinicRepository.findById(clinicId)).thenReturn(Optional.of(clinic()));
        when(clinicStaffRepository.findByClinicIdAndUserId(clinicId, inactiveUser))
                .thenReturn(Optional.of(ClinicStaff.builder().active(false).build()));
        when(clinicStaffRepository.findByClinicIdAndUserId(clinicId, outsider)).thenReturn(Optional.empty());

        assertThrows(IllegalStateException.class, () -> service.getClinic(inactiveUser, clinicId));
        assertThrows(IllegalStateException.class, () -> service.getClinic(outsider, clinicId));
    }

    // ---------- getClinicsByOwner ----------

    @Test
    void getClinicsByOwnerMergesOwnedAndMemberClinicsWithoutDuplicates() {
        Clinic owned = clinic();
        UUID memberClinicId = UUID.randomUUID();
        UUID inactiveClinicId = UUID.randomUUID();
        Clinic member = Clinic.builder().id(memberClinicId).ownerUserId(UUID.randomUUID()).name("Otra").build();
        when(clinicRepository.findByOwnerUserId(ownerId)).thenReturn(List.of(owned));
        when(clinicStaffRepository.findByUserId(ownerId)).thenReturn(List.of(
                ClinicStaff.builder().clinicId(clinicId).active(true).build(),
                ClinicStaff.builder().clinicId(memberClinicId).active(true).build(),
                ClinicStaff.builder().clinicId(inactiveClinicId).active(false).build()));
        when(clinicRepository.findById(clinicId)).thenReturn(Optional.of(owned));
        when(clinicRepository.findById(memberClinicId)).thenReturn(Optional.of(member));

        List<Clinic> result = service.getClinicsByOwner(ownerId);

        assertEquals(List.of(owned, member), result);
        verify(clinicRepository, never()).findById(inactiveClinicId);
    }

    @Test
    void getClinicsByOwnerSkipsMembershipsWhoseClinicNoLongerExists() {
        when(clinicRepository.findByOwnerUserId(ownerId)).thenReturn(List.of());
        UUID missingClinicId = UUID.randomUUID();
        when(clinicStaffRepository.findByUserId(ownerId))
                .thenReturn(List.of(ClinicStaff.builder().clinicId(missingClinicId).active(true).build()));
        when(clinicRepository.findById(missingClinicId)).thenReturn(Optional.empty());

        assertTrue(service.getClinicsByOwner(ownerId).isEmpty());
    }

    // ---------- getSettings ----------

    @Test
    void getSettingsReturnsEmptyForUnknownClinic() {
        when(clinicRepository.findById(clinicId)).thenReturn(Optional.empty());

        assertFalse(service.getSettings(clinicId).isPresent());
    }

    @Test
    void getSettingsAppliesDefaultsWhenNotConfigured() {
        when(clinicRepository.findById(clinicId)).thenReturn(Optional.of(clinic()));

        ClinicSettings settings = service.getSettings(clinicId).orElseThrow();

        assertEquals(clinicId, settings.clinicId());
        assertEquals(3, settings.materialReservationLeadDays());
        assertEquals(ClinicSpecialty.SIN_CONFIGURAR, settings.specialty());
    }

    @Test
    void getSettingsReturnsConfiguredValues() {
        Clinic configured = clinic();
        configured.setMaterialReservationLeadDays(7);
        configured.setSpecialty(ClinicSpecialty.ODONTOLOGIA);
        when(clinicRepository.findById(clinicId)).thenReturn(Optional.of(configured));

        ClinicSettings settings = service.getSettings(clinicId).orElseThrow();

        assertEquals(7, settings.materialReservationLeadDays());
        assertEquals(ClinicSpecialty.ODONTOLOGIA, settings.specialty());
    }

    private Clinic update(String name, Integer leadDays) {
        return service.updateClinic(ownerId, clinicId, name, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, leadDays);
    }
}
