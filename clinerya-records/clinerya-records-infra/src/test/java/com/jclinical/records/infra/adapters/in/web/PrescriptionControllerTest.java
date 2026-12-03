package com.jclinical.records.infra.adapters.in.web;

import com.jclinical.records.domain.model.Prescription;
import com.jclinical.records.domain.model.PrescriptionItem;
import com.jclinical.records.domain.model.PrescriptionStatus;
import com.jclinical.records.domain.ports.in.ManagePrescriptionsUseCase;
import com.jclinical.records.domain.ports.in.ManageRecordAccessLogUseCase;
import com.jclinical.records.infra.adapters.in.web.dto.IssuePrescriptionRequest;
import com.jclinical.users.domain.model.User;
import com.jclinical.users.infra.security.CurrentUserResolver;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PrescriptionControllerTest {

    @Mock ManagePrescriptionsUseCase prescriptions;
    @Mock CurrentUserResolver currentUserResolver;
    @Mock ManageRecordAccessLogUseCase accessLogUseCase;
    @Mock HttpServletRequest servletRequest;

    private PrescriptionController controller;
    private UUID userId;
    private UUID clinicId;
    private UUID patientId;
    private UUID prescriptionId;

    @BeforeEach
    void setUp() {
        controller = new PrescriptionController(prescriptions, currentUserResolver, accessLogUseCase);
        userId = UUID.randomUUID();
        clinicId = UUID.randomUUID();
        patientId = UUID.randomUUID();
        prescriptionId = UUID.randomUUID();
        when(currentUserResolver.getCurrentUser()).thenReturn(User.builder().id(userId).fullName("Dr. A").email("a@example.test").build());
        when(servletRequest.getRemoteAddr()).thenReturn("192.0.2.11");
        when(servletRequest.getHeader("User-Agent")).thenReturn("JUnit");
    }

    @Test
    void issuesPrescriptionMapsItemsAndWritesAccessLog() {
        UUID doctorId = UUID.randomUUID();
        UUID appointmentId = UUID.randomUUID();
        IssuePrescriptionRequest.ItemDto item = IssuePrescriptionRequest.ItemDto.builder().medicationName("Ibuprofeno")
                .dosage("400 mg").frequency("cada 8 horas").duration("3 días").instructions("con alimentos").build();
        IssuePrescriptionRequest request = IssuePrescriptionRequest.builder().patientId(patientId).doctorId(doctorId)
                .appointmentId(appointmentId).notes("dolor").items(List.of(item)).build();
        Prescription prescription = prescription(doctorId, appointmentId);
        when(prescriptions.issuePrescription(any(), any(), any(), any(), any(), any(), any())).thenReturn(prescription);

        var response = controller.issuePrescription(clinicId, request, servletRequest);

        assertEquals(HttpStatus.CREATED, response.getStatusCode());
        assertEquals("Ibuprofeno", response.getBody().getItems().getFirst().getMedicationName());
        assertEquals("ISSUED", response.getBody().getStatus());
        ArgumentCaptor<List<PrescriptionItem>> items = ArgumentCaptor.forClass(List.class);
        verify(prescriptions).issuePrescription(org.mockito.ArgumentMatchers.eq(clinicId), org.mockito.ArgumentMatchers.eq(patientId),
                org.mockito.ArgumentMatchers.eq(doctorId), org.mockito.ArgumentMatchers.eq(appointmentId),
                org.mockito.ArgumentMatchers.eq("dolor"), items.capture(), org.mockito.ArgumentMatchers.eq(userId));
        assertEquals("con alimentos", items.getValue().getFirst().getInstructions());
        verify(accessLogUseCase).logAccess(clinicId, patientId, userId, "Dr. A", "PRESCRIPTION", prescriptionId,
                "WRITE", "192.0.2.11", "JUnit");
    }

    @Test
    void handlesNullItemsAndListsAndFindsPrescriptions() {
        IssuePrescriptionRequest emptyRequest = IssuePrescriptionRequest.builder().patientId(patientId)
                .doctorId(UUID.randomUUID()).items(null).build();
        Prescription prescription = prescription(UUID.randomUUID(), null);
        when(prescriptions.issuePrescription(any(), any(), any(), any(), any(), any(), any())).thenReturn(prescription);
        when(prescriptions.getPrescriptionsByPatient(clinicId, patientId, userId)).thenReturn(List.of(prescription));
        when(prescriptions.getPrescriptionById(clinicId, prescriptionId, userId)).thenReturn(prescription);

        assertEquals(HttpStatus.CREATED, controller.issuePrescription(clinicId, emptyRequest, servletRequest).getStatusCode());
        verify(prescriptions).issuePrescription(org.mockito.ArgumentMatchers.eq(clinicId), org.mockito.ArgumentMatchers.eq(patientId),
                any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.eq(List.of()),
                org.mockito.ArgumentMatchers.eq(userId));
        assertEquals(1, controller.getPrescriptionsByPatient(clinicId, patientId, servletRequest).getBody().size());
        assertEquals(prescriptionId, controller.getPrescriptionById(clinicId, prescriptionId, servletRequest).getBody().getId());
    }

    private Prescription prescription(UUID doctorId, UUID appointmentId) {
        return Prescription.builder().id(prescriptionId).clinicId(clinicId).patientId(patientId).doctorId(doctorId)
                .appointmentId(appointmentId).notes("dolor").status(PrescriptionStatus.ISSUED)
                .items(List.of(PrescriptionItem.builder().id(UUID.randomUUID()).medicationName("Ibuprofeno")
                        .dosage("400 mg").frequency("cada 8 horas").duration("3 días").instructions("con alimentos").build())).build();
    }
}
