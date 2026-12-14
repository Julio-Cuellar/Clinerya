package com.jclinical.patients.infra;

import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.core.security.ClinicMembershipPort;
import com.jclinical.patients.domain.model.Address;
import com.jclinical.patients.domain.model.BloodType;
import com.jclinical.patients.domain.model.EmergencyContact;
import com.jclinical.patients.domain.model.Gender;
import com.jclinical.patients.domain.model.MaritalStatus;
import com.jclinical.patients.domain.model.Patient;
import com.jclinical.patients.domain.ports.in.DeletePatientUseCase;
import com.jclinical.patients.domain.ports.in.GetPatientUseCase;
import com.jclinical.patients.domain.ports.in.RegisterPatientUseCase;
import com.jclinical.patients.domain.ports.in.UpdatePatientUseCase;
import com.jclinical.patients.infra.adapters.in.web.PatientController;
import com.jclinical.patients.infra.adapters.in.web.dto.RegisterPatientRequest;
import com.jclinical.patients.infra.adapters.in.web.dto.UpdatePatientRequest;
import com.jclinical.users.infra.security.CurrentUserResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PatientControllerTest {

    @Mock RegisterPatientUseCase registerPatient;
    @Mock GetPatientUseCase getPatient;
    @Mock UpdatePatientUseCase updatePatient;
    @Mock DeletePatientUseCase deletePatient;
    @Mock CurrentUserResolver currentUser;
    @Mock com.jclinical.core.plan.ClinicPlanEntitlementPort planPort;
    @Mock ClinicMembershipPort membership;
    @InjectMocks PatientController controller;

    private final UUID clinicId = UUID.randomUUID();
    private final UUID patientId = UUID.randomUUID();
    private final UUID actorId = UUID.randomUUID();
    private Patient patient;

    @BeforeEach
    void setUp() {
        patient = Patient.builder().id(patientId).clinicId(clinicId).firstName("Ana").lastNamePaterno("Díaz")
                .dateOfBirth(LocalDate.of(1990, 1, 1)).gender(Gender.FEMALE).phone("5551234567")
                .address(Address.builder().street("Centro").build())
                .emergencyContact(EmergencyContact.builder().fullName("Luis Díaz").relationship("Padre").build()).build();
        when(currentUser.getCurrentUserId()).thenReturn(actorId);
        when(membership.isActiveStaffMember(actorId, clinicId)).thenReturn(true);
    }

    @Test
    void registersPatientAfterMembershipCheckAndMapsResponse() {
        when(registerPatient.registerPatient(any())).thenReturn(patient);
        var request = new RegisterPatientRequest(clinicId, "Ana", "Díaz", null, null, patient.getDateOfBirth(),
                Gender.FEMALE, patient.getPhone(), null, null, MaritalStatus.SINGLE, "Mexicana", BloodType.O_POSITIVE,
                patient.getAddress(), patient.getEmergencyContact(), null);

        var response = controller.register(request);

        assertEquals(201, response.getStatusCode().value());
        assertEquals(patientId, response.getBody().id());
        assertEquals("Centro", response.getBody().address().getStreet());
        assertEquals("Luis Díaz", response.getBody().emergencyContact().getFullName());
        var command = ArgumentCaptor.forClass(RegisterPatientUseCase.RegisterPatientCommand.class);
        verify(registerPatient).registerPatient(command.capture());
        assertEquals(clinicId, command.getValue().clinicId());
        verify(membership).isActiveStaffMember(actorId, clinicId);
    }

    @Test
    void getsPatientByIdAndReturnsNotFoundWhenMissing() {
        when(getPatient.getPatientById(patientId)).thenReturn(Optional.of(patient));
        assertEquals(patientId, controller.getById(patientId).getBody().id());
        when(getPatient.getPatientById(patientId)).thenReturn(Optional.empty());
        assertEquals(404, controller.getById(patientId).getStatusCode().value());
    }

    @Test
    void listsPatientsForAuthorizedClinic() {
        when(getPatient.getPatientsByClinic(clinicId)).thenReturn(List.of(patient));

        var response = controller.getByClinic(clinicId);

        assertEquals(List.of(patientId), response.getBody().stream().map(row -> row.id()).toList());
        verify(membership).isActiveStaffMember(actorId, clinicId);
    }

    @Test
    void updatesAndDeletesExistingPatientOrReturnsNotFound() {
        when(getPatient.getPatientById(patientId)).thenReturn(Optional.of(patient));
        when(updatePatient.updatePatient(any())).thenReturn(Optional.of(patient));
        when(deletePatient.deletePatient(patientId, clinicId)).thenReturn(true);

        var updated = controller.update(patientId, new UpdatePatientRequest("Ana", "Díaz", null, null,
                patient.getDateOfBirth(), Gender.FEMALE, patient.getPhone(), null, null, null, null, null,
                patient.getAddress(), patient.getEmergencyContact()));
        var deleted = controller.delete(patientId);
        assertEquals(patientId, updated.getBody().id());
        assertEquals(204, deleted.getStatusCode().value());

        when(updatePatient.updatePatient(any())).thenReturn(Optional.empty());
        when(deletePatient.deletePatient(patientId, clinicId)).thenReturn(false);
        assertEquals(404, controller.update(patientId, new UpdatePatientRequest("Ana", "Díaz", null, null,
                patient.getDateOfBirth(), Gender.FEMALE, patient.getPhone(), null, null, null, null, null,
                patient.getAddress(), patient.getEmergencyContact())).getStatusCode().value());
        assertEquals(404, controller.delete(patientId).getStatusCode().value());
    }

    @Test
    void deniesClinicActionsToNonMembers() {
        when(membership.isActiveStaffMember(actorId, clinicId)).thenReturn(false);
        assertThrows(ClinicAccessDeniedException.class, () -> controller.register(new RegisterPatientRequest(
                clinicId, "Ana", "Díaz", null, null, patient.getDateOfBirth(), Gender.FEMALE, patient.getPhone(),
                null, null, null, null, null, null, null, null)));
        when(getPatient.getPatientById(patientId)).thenReturn(Optional.of(patient));
        assertThrows(ClinicAccessDeniedException.class, () -> controller.getById(patientId));
    }
}
