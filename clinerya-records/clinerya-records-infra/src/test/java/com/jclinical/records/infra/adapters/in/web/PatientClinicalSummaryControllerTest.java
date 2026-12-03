package com.jclinical.records.infra.adapters.in.web;

import com.jclinical.records.domain.model.AllergyCategory;
import com.jclinical.records.domain.model.AllergySeverity;
import com.jclinical.records.domain.model.ClinicalDataSource;
import com.jclinical.records.domain.model.ClinicalReviewKind;
import com.jclinical.records.domain.model.ConditionStatus;
import com.jclinical.records.domain.model.PatientAllergy;
import com.jclinical.records.domain.model.PatientCondition;
import com.jclinical.records.domain.model.PatientMedication;
import com.jclinical.records.domain.ports.in.ManagePatientClinicalSummaryUseCase;
import com.jclinical.records.domain.ports.in.ManagePatientClinicalSummaryUseCase.AllergyInput;
import com.jclinical.records.domain.ports.in.ManagePatientClinicalSummaryUseCase.ConditionInput;
import com.jclinical.records.domain.ports.in.ManagePatientClinicalSummaryUseCase.MedicationInput;
import com.jclinical.records.domain.ports.in.ManageRecordAccessLogUseCase;
import com.jclinical.records.infra.adapters.in.web.dto.PatientClinicalSummaryResponse;
import com.jclinical.users.domain.model.User;
import com.jclinical.users.infra.security.CurrentUserResolver;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PatientClinicalSummaryControllerTest {

    @Mock ManagePatientClinicalSummaryUseCase summaryUseCase;
    @Mock CurrentUserResolver currentUserResolver;
    @Mock ManageRecordAccessLogUseCase accessLogUseCase;
    @Mock HttpServletRequest servletRequest;

    private PatientClinicalSummaryController controller;
    private UUID patientId;
    private UUID clinicId;
    private UUID userId;

    @BeforeEach
    void setUp() {
        controller = new PatientClinicalSummaryController(summaryUseCase, currentUserResolver, accessLogUseCase);
        patientId = UUID.randomUUID();
        clinicId = UUID.randomUUID();
        userId = UUID.randomUUID();
        when(currentUserResolver.getCurrentUser()).thenReturn(User.builder().id(userId)
                .fullName("  Dra. Ana  ").email("ana@example.test").build());
        when(servletRequest.getRemoteAddr()).thenReturn("192.0.2.9");
        when(servletRequest.getHeader("User-Agent")).thenReturn("JUnit");
    }

    @Test
    void mapsClinicalSummaryAndWritesReviewChangesAndReadLog() {
        LocalDateTime now = LocalDateTime.now();
        when(summaryUseCase.getSummary(patientId, clinicId, userId)).thenReturn(
                new ManagePatientClinicalSummaryUseCase.ClinicalSummary(patientId, "A+", List.of(), List.of(), List.of(), now,
                        new ManagePatientClinicalSummaryUseCase.ReviewStatus(true, "Dra. Ana", now),
                        ManagePatientClinicalSummaryUseCase.ReviewStatus.empty(),
                        ManagePatientClinicalSummaryUseCase.ReviewStatus.empty()));

        var response = controller.getSummary(patientId, clinicId, servletRequest);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("A+", response.getBody().bloodType());
        assertEquals(true, response.getBody().allergiesReview().noneReported());
        assertEquals(now, response.getBody().lastNoteAt());

        var review = new PatientClinicalSummaryController.ReviewRequest(true);
        assertEquals(HttpStatus.NO_CONTENT, controller.setAllergyReview(patientId, clinicId, review, servletRequest).getStatusCode());
        controller.setConditionReview(patientId, clinicId, review, servletRequest);
        controller.setMedicationReview(patientId, clinicId, review, servletRequest);
        verify(summaryUseCase).setClinicalReview(patientId, clinicId, userId, "Dra. Ana", ClinicalReviewKind.ALLERGIES, true);
        verify(summaryUseCase).setClinicalReview(patientId, clinicId, userId, "Dra. Ana", ClinicalReviewKind.CONDITIONS, true);
        verify(summaryUseCase).setClinicalReview(patientId, clinicId, userId, "Dra. Ana", ClinicalReviewKind.MEDICATIONS, true);
        verify(accessLogUseCase).logAccess(clinicId, patientId, userId, "Dra. Ana", "CLINICAL_SUMMARY", null,
                "READ", "192.0.2.9", "JUnit");
    }

    @Test
    void createsUpdatesAndRemovesAllergies() {
        UUID allergyId = UUID.randomUUID();
        AllergyInput input = new AllergyInput("Polen", "Rinitis", AllergySeverity.MODERATE, AllergyCategory.ENVIRONMENTAL);
        PatientAllergy saved = PatientAllergy.builder().id(allergyId).patientId(patientId).clinicId(clinicId)
                .substance("Polen").reaction("Rinitis").severity(AllergySeverity.MODERATE)
                .category(AllergyCategory.ENVIRONMENTAL).source(ClinicalDataSource.MANUAL).notedByUserName("Dra. Ana").build();
        when(summaryUseCase.addAllergy(patientId, clinicId, userId, "Dra. Ana", input)).thenReturn(saved);
        when(summaryUseCase.updateAllergy(allergyId, patientId, clinicId, userId, "Dra. Ana", input)).thenReturn(saved);

        var created = controller.addAllergy(patientId, clinicId, input, servletRequest);
        var updated = controller.updateAllergy(patientId, allergyId, clinicId, input, servletRequest);
        var removed = controller.removeAllergy(patientId, allergyId, clinicId, servletRequest);
        assertEquals(HttpStatus.CREATED, created.getStatusCode());
        assertEquals("MODERATE", created.getBody().severity());
        assertEquals(HttpStatus.OK, updated.getStatusCode());
        assertEquals("Polen", updated.getBody().substance());
        assertEquals(HttpStatus.NO_CONTENT, removed.getStatusCode());
        verify(summaryUseCase).removeAllergy(allergyId, patientId, clinicId, userId);
        verify(accessLogUseCase, org.mockito.Mockito.times(3)).logAccess(clinicId, patientId, userId,
                "Dra. Ana", "PATIENT_ALLERGY", allergyId, "WRITE", "192.0.2.9", "JUnit");
    }

    @Test
    void createsUpdatesAndRemovesConditionsAndMedications() {
        UUID conditionId = UUID.randomUUID();
        UUID medicationId = UUID.randomUUID();
        ConditionInput conditionInput = new ConditionInput("Asma", "J45", ConditionStatus.ACTIVE, LocalDate.of(2020, 1, 1));
        MedicationInput medicationInput = new MedicationInput("Salbutamol", "2 disparos", "cada 8 horas",
                true, LocalDate.of(2025, 1, 1), null, UUID.randomUUID());
        PatientCondition condition = PatientCondition.builder().id(conditionId).name("Asma").icd10Code("J45")
                .status(ConditionStatus.ACTIVE).onsetDate(conditionInput.onsetDate()).source(ClinicalDataSource.MANUAL).build();
        PatientMedication medication = PatientMedication.builder().id(medicationId).medicationName("Salbutamol")
                .dose("2 disparos").schedule("cada 8 horas").active(true).startedOn(medicationInput.startedOn())
                .prescriptionId(medicationInput.prescriptionId()).source(ClinicalDataSource.MANUAL).build();
        when(summaryUseCase.addCondition(patientId, clinicId, userId, "Dra. Ana", conditionInput)).thenReturn(condition);
        when(summaryUseCase.updateCondition(conditionId, patientId, clinicId, userId, "Dra. Ana", conditionInput)).thenReturn(condition);
        when(summaryUseCase.addMedication(patientId, clinicId, userId, "Dra. Ana", medicationInput)).thenReturn(medication);
        when(summaryUseCase.updateMedication(medicationId, patientId, clinicId, userId, "Dra. Ana", medicationInput)).thenReturn(medication);

        assertEquals("J45", controller.addCondition(patientId, clinicId, conditionInput, servletRequest).getBody().icd10Code());
        assertEquals(HttpStatus.OK, controller.updateCondition(patientId, conditionId, clinicId, conditionInput, servletRequest).getStatusCode());
        assertEquals(HttpStatus.NO_CONTENT, controller.removeCondition(patientId, conditionId, clinicId, servletRequest).getStatusCode());
        assertEquals("Salbutamol", controller.addMedication(patientId, clinicId, medicationInput, servletRequest).getBody().medicationName());
        PatientClinicalSummaryResponse.MedicationDto updated = controller.updateMedication(
                patientId, medicationId, clinicId, medicationInput, servletRequest).getBody();
        assertEquals(true, updated.active());
        assertEquals(HttpStatus.NO_CONTENT, controller.removeMedication(patientId, medicationId, clinicId, servletRequest).getStatusCode());
        verify(summaryUseCase).removeCondition(conditionId, patientId, clinicId, userId);
        verify(summaryUseCase).removeMedication(medicationId, patientId, clinicId, userId);
    }
}
