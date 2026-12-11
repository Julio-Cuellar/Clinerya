package com.jclinical.patients.domain.service;

import com.jclinical.patients.domain.model.Gender;
import com.jclinical.patients.domain.model.Patient;
import com.jclinical.patients.domain.ports.in.RegisterPatientUseCase.RegisterPatientCommand;
import com.jclinical.patients.domain.ports.in.UpdatePatientUseCase.UpdatePatientCommand;
import com.jclinical.patients.domain.ports.out.PatientRepositoryPort;
import com.jclinical.patients.domain.ports.out.PatientHistoryPort;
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
import static org.junit.jupiter.api.Assertions.assertNull;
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
    private final PatientHistoryPort historyPort = mock(PatientHistoryPort.class);
    private final PatientService service = new PatientService(repository, historyPort);
    private final UUID clinicId = UUID.randomUUID();
    private final UUID patientId = UUID.randomUUID();
    private final Patient existing = Patient.builder().id(patientId).clinicId(clinicId).firstName("Ana")
            .lastNamePaterno("Díaz").curp("GODE561231HDFRRN09").createdAt(LocalDateTime.now().minusDays(2)).build();

    @BeforeEach
    void resetMocks() {
        org.mockito.Mockito.reset(repository);
        org.mockito.Mockito.reset(historyPort);
    }

    @Test
    void registersPatientAndNormalizesCurp() {
        when(repository.existsByCurpAndClinicId("GODE561231HDFRRN09", clinicId)).thenReturn(false);
        when(repository.save(any(Patient.class))).thenAnswer(invocation -> invocation.getArgument(0));
        Patient created = service.registerPatient(command("  gode561231hdfrrn09  "));
        assertEquals(clinicId, created.getClinicId());
        assertEquals("GODE561231HDFRRN09", created.getCurp());
        assertEquals(LocalDate.of(1990, 1, 1), created.getDateOfBirth());
        assertNotNull(created.getId());
        assertNotNull(created.getCreatedAt());
        assertNotNull(created.getUpdatedAt());
        verify(repository).existsByCurpAndClinicId("GODE561231HDFRRN09", clinicId);
    }

    @Test
    void lowercaseDuplicateCurpIsRejectedWithTheDuplicateMessage() {
        when(repository.existsByCurpAndClinicId("GODE561231HDFRRN09", clinicId)).thenReturn(true);

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> service.registerPatient(command("  gode561231hdfrrn09  ")));

        assertEquals("Ya existe un paciente registrado con el mismo CURP en esta clínica", error.getMessage());
        verify(repository).existsByCurpAndClinicId("GODE561231HDFRRN09", clinicId);
        verify(repository, never()).save(any(Patient.class));
    }

    @Test
    void skipsCurpLookupWhenAbsentAndRejectsDuplicates() {
        when(repository.save(any(Patient.class))).thenAnswer(invocation -> invocation.getArgument(0));
        assertEquals("", service.registerPatient(command("  ")).getCurp());
        verify(repository, never()).existsByCurpAndClinicId(any(), any());
        clearInvocations(repository);

        assertNull(service.registerPatient(command(null)).getCurp());
        verify(repository, never()).existsByCurpAndClinicId(any(), any());
        clearInvocations(repository);

        when(repository.existsByCurpAndClinicId("GODE561231HDFRRN09", clinicId)).thenReturn(true);
        assertThrows(IllegalArgumentException.class, () -> service.registerPatient(command("GODE561231HDFRRN09")));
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
        Patient updated = service.updatePatient(updateCommand("  PEPJ800101MDFRRL01 ")).orElseThrow();
        assertEquals(patientId, updated.getId());
        assertEquals(clinicId, updated.getClinicId());
        assertEquals("PEPJ800101MDFRRL01", updated.getCurp());
        assertEquals(existing.getCreatedAt(), updated.getCreatedAt());
        assertTrue(updated.getUpdatedAt().isAfter(existing.getCreatedAt()));

        UUID missingPatientId = UUID.randomUUID();
        when(repository.findById(missingPatientId)).thenReturn(Optional.empty());
        assertTrue(service.updatePatient(updateCommand(missingPatientId, " ")).isEmpty());
    }

    @Test
    void updateNormalizesLowercaseCurpBeforeCheckingAndSaving() {
        when(repository.findById(patientId)).thenReturn(Optional.of(existing));
        when(repository.existsByCurpAndClinicId("PEPJ800101MDFRRL01", clinicId)).thenReturn(false);
        when(repository.save(any(Patient.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Patient updated = service.updatePatient(updateCommand("  pepj800101mdfrrl01 ")).orElseThrow();

        assertEquals("PEPJ800101MDFRRL01", updated.getCurp());
        verify(repository).existsByCurpAndClinicId("PEPJ800101MDFRRL01", clinicId);
        verify(repository).save(org.mockito.ArgumentMatchers.argThat(
                patient -> "PEPJ800101MDFRRL01".equals(patient.getCurp())));
    }

    @Test
    void updateContinuesToAllowNullAndBlankCurp() {
        when(repository.findById(patientId)).thenReturn(Optional.of(existing));
        when(repository.save(any(Patient.class))).thenAnswer(invocation -> invocation.getArgument(0));

        assertNull(service.updatePatient(updateCommand(null)).orElseThrow().getCurp());
        assertEquals("", service.updatePatient(updateCommand("  ")).orElseThrow().getCurp());

        verify(repository, never()).existsByCurpAndClinicId(any(), any());
    }

    @Test
    void updateSkipsUnchangedCurpAndRejectsConflicts() {
        when(repository.findById(patientId)).thenReturn(Optional.of(existing));
        when(repository.save(any(Patient.class))).thenAnswer(invocation -> invocation.getArgument(0));
        assertEquals(existing.getCurp(), service.updatePatient(updateCommand("  gode561231hdfrrn09 ")).orElseThrow().getCurp());
        verify(repository, never()).existsByCurpAndClinicId(any(), any());

        when(repository.existsByCurpAndClinicId("PEPJ800101MDFRRL01", clinicId)).thenReturn(true);
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> service.updatePatient(updateCommand("  pepj800101mdfrrl01 ")));
        assertEquals("Ya existe un paciente registrado con el mismo CURP en esta clínica", error.getMessage());
        verify(repository).existsByCurpAndClinicId("PEPJ800101MDFRRL01", clinicId);
    }

    @Test
    void deletesOnlyPatientsThatExist() {
        when(repository.existsById(patientId)).thenReturn(true, false);
        when(repository.findById(patientId)).thenReturn(Optional.of(existing));
        when(historyPort.hasHistory(patientId, clinicId)).thenReturn(false);
        assertTrue(service.deletePatient(patientId));
        assertFalse(service.deletePatient(patientId));
        verify(historyPort).hasHistory(patientId, clinicId);
        verify(repository).deleteById(patientId);
    }

    @Test
    void blocksDeletionWhenPatientHasHistory() {
        when(repository.existsById(patientId)).thenReturn(true);
        when(repository.findById(patientId)).thenReturn(Optional.of(existing));
        when(historyPort.hasHistory(patientId, clinicId)).thenReturn(true);

        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> service.deletePatient(patientId, clinicId));

        assertEquals("No se puede eliminar un paciente con citas, notas clínicas o cobros registrados.",
                exception.getMessage());
        verify(historyPort).hasHistory(patientId, clinicId);
        verify(repository, never()).deleteById(patientId);
    }

    @Test
    void deletesPatientWhenItHasNoHistory() {
        when(repository.existsById(patientId)).thenReturn(true);
        when(repository.findById(patientId)).thenReturn(Optional.of(existing));
        when(historyPort.hasHistory(patientId, clinicId)).thenReturn(false);

        assertTrue(service.deletePatient(patientId, clinicId));

        verify(historyPort).hasHistory(patientId, clinicId);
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
