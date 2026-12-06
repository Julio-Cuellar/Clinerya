package com.jclinical.patients.domain.service;

import com.jclinical.patients.domain.model.Gender;
import com.jclinical.patients.domain.model.Patient;
import com.jclinical.patients.domain.ports.in.RegisterPatientUseCase.RegisterPatientCommand;
import com.jclinical.patients.domain.ports.in.UpdatePatientUseCase.UpdatePatientCommand;
import com.jclinical.patients.domain.ports.out.PatientRepositoryPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PatientServiceTest {

    private final PatientRepositoryPort repository = mock(PatientRepositoryPort.class);
    private final PatientService service = new PatientService(repository);
    private final UUID clinicId = UUID.randomUUID();
    private final UUID patientId = UUID.randomUUID();
    private final Patient existing = Patient.builder().id(patientId).clinicId(clinicId).firstName("Ana")
            .lastNamePaterno("Díaz").curp("ABCD010101XX1").createdAt(LocalDateTime.now().minusDays(2)).build();

    @BeforeEach
    void resetMocks() {
        org.mockito.Mockito.reset(repository);
    }

    @Test
    void registersPatientAndNormalizesCurp() {
        when(repository.existsByCurpAndClinicId("abcd010101xx1", clinicId)).thenReturn(false);
        when(repository.save(any(Patient.class))).thenAnswer(invocation -> invocation.getArgument(0));
        Patient created = service.registerPatient(command("  abcd010101xx1  "));
        assertEquals(clinicId, created.getClinicId());
        assertEquals("ABCD010101XX1", created.getCurp());
        assertEquals(LocalDate.of(1990, 1, 1), created.getDateOfBirth());
        assertNotNull(created.getId());
        assertNotNull(created.getCreatedAt());
        assertNotNull(created.getUpdatedAt());
        verify(repository).existsByCurpAndClinicId("abcd010101xx1", clinicId);
    }

    @Test
    void skipsCurpLookupWhenAbsentAndRejectsDuplicates() {
        when(repository.save(any(Patient.class))).thenAnswer(invocation -> invocation.getArgument(0));
        assertEquals("", service.registerPatient(command("  ")).getCurp());
        verify(repository, never()).existsByCurpAndClinicId(any(), any());
        clearInvocations(repository);

        when(repository.existsByCurpAndClinicId("abcd010101xx1", clinicId)).thenReturn(true);
        assertThrows(IllegalArgumentException.class, () -> service.registerPatient(command("abcd010101xx1")));
        verify(repository, never()).save(any(Patient.class));
    }

    @Test
    void retrievesPatientsByIdAndClinic() {
        when(repository.findById(patientId)).thenReturn(Optional.of(existing));
        when(repository.findByClinicId(clinicId)).thenReturn(List.of(existing));
        assertEquals(Optional.of(existing), service.getPatientById(patientId));
        assertEquals(List.of(existing), service.getPatientsByClinic(clinicId));
    }

    @Test
    void updatesExistingPatientAndPreservesClinicAndCreationTime() {
        when(repository.findById(patientId)).thenReturn(Optional.of(existing));
        when(repository.save(any(Patient.class))).thenAnswer(invocation -> invocation.getArgument(0));
        Patient updated = service.updatePatient(updateCommand("  wxyz020202xx2 ")).orElseThrow();
        assertEquals(patientId, updated.getId());
        assertEquals(clinicId, updated.getClinicId());
        assertEquals("WXYZ020202XX2", updated.getCurp());
        assertEquals(existing.getCreatedAt(), updated.getCreatedAt());
        assertTrue(updated.getUpdatedAt().isAfter(existing.getCreatedAt()));

        UUID missingPatientId = UUID.randomUUID();
        when(repository.findById(missingPatientId)).thenReturn(Optional.empty());
        assertTrue(service.updatePatient(updateCommand(missingPatientId, " ")).isEmpty());
    }

    @Test
    void updateSkipsUnchangedCurpAndRejectsConflicts() {
        when(repository.findById(patientId)).thenReturn(Optional.of(existing));
        when(repository.save(any(Patient.class))).thenAnswer(invocation -> invocation.getArgument(0));
        assertEquals(existing.getCurp(), service.updatePatient(updateCommand("  abcd010101xx1 ")).orElseThrow().getCurp());
        verify(repository, never()).existsByCurpAndClinicId(any(), any());

        when(repository.existsByCurpAndClinicId("WXYZ020202XX2", clinicId)).thenReturn(true);
        assertThrows(IllegalArgumentException.class, () -> service.updatePatient(updateCommand("wxyz020202xx2")));
    }

    @Test
    void deletesOnlyPatientsThatExist() {
        when(repository.existsById(patientId)).thenReturn(true, false);
        assertTrue(service.deletePatient(patientId));
        assertFalse(service.deletePatient(patientId));
        verify(repository).deleteById(patientId);
    }

    private RegisterPatientCommand command(String curp) {
        return new RegisterPatientCommand(clinicId, "Ana", "Díaz", null, curp, LocalDate.of(1990, 1, 1),
                Gender.FEMALE, "5550000000", null, null, null, null, null, null, null);
    }

    private UpdatePatientCommand updateCommand(String curp) {
        return updateCommand(patientId, curp);
    }

    private UpdatePatientCommand updateCommand(UUID id, String curp) {
        return new UpdatePatientCommand(id, "Ana María", "Díaz", null, curp, LocalDate.of(1990, 1, 1),
                Gender.FEMALE, "5551112222", null, null, null, null, null, null, null);
    }
}
