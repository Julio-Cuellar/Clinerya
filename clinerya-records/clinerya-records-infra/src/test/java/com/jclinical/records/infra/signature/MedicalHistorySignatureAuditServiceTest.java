package com.jclinical.records.infra.signature;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.records.domain.model.DocumentSignature;
import com.jclinical.records.domain.model.DocumentSignatureStatus;
import com.jclinical.records.domain.model.MedicalHistory;
import com.jclinical.records.domain.model.MedicalHistoryTemplate;
import com.jclinical.records.domain.model.SignatureDocumentType;
import com.jclinical.records.domain.model.SignerType;
import com.jclinical.records.domain.ports.out.DocumentSignatureRepositoryPort;
import com.jclinical.records.domain.ports.out.MedicalHistoryTemplateRepositoryPort;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MedicalHistorySignatureAuditServiceTest {

    @Mock MedicalHistoryTemplateRepositoryPort templates;
    @Mock DocumentSignatureRepositoryPort signatures;

    private MedicalHistorySignatureAuditService service;
    private UUID historyId;
    private UUID patientId;
    private UUID clinicId;
    private UUID templateId;
    private UUID doctorId;

    @BeforeEach
    void setUp() {
        service = new MedicalHistorySignatureAuditService(new ObjectMapper(), templates, signatures);
        historyId = UUID.randomUUID();
        patientId = UUID.randomUUID();
        clinicId = UUID.randomUUID();
        templateId = UUID.randomUUID();
        doctorId = UUID.randomUUID();
    }

    @Test
    void savesDoctorAndPatientSignaturesWithHashesAndResolvedNames() {
        String schema = "{\"pages\":[{\"elements\":["
                + "{\"id\":\"doctor-sign\",\"type\":\"signature_doctor\",\"label\":\"Médico\"},"
                + "{\"id\":\"patient-sign\",\"type\":\"signature_patient\",\"label\":\"Paciente\"}]}]}";
        String answers = "{\"doctor-sign\":\"data:image/png;base64,ZmFrZQ==\","
                + "\"patient-sign\":\"data:image/png;base64,c2ln\",\"nombre\":\"  Ana López  \"}";
        MedicalHistory history = history(answers);
        when(templates.findByIdAndClinicId(templateId, clinicId)).thenReturn(Optional.of(template(schema)));

        service.recordSignatures(history, null, doctorId, "  Dra. García  ", "192.0.2.2", "JUnit");

        ArgumentCaptor<DocumentSignature> saved = ArgumentCaptor.forClass(DocumentSignature.class);
        verify(signatures, org.mockito.Mockito.times(2)).save(saved.capture());
        List<DocumentSignature> documents = saved.getAllValues();
        DocumentSignature doctor = documents.stream().filter(item -> item.getSignerType() == SignerType.DOCTOR).findFirst().orElseThrow();
        DocumentSignature patient = documents.stream().filter(item -> item.getSignerType() == SignerType.PATIENT).findFirst().orElseThrow();
        assertEquals("Dra. García", doctor.getSignerName());
        assertEquals(doctorId, doctor.getSignerUserId());
        assertEquals("Ana López", patient.getSignerName());
        assertNull(patient.getSignerUserId());
        assertEquals("doctor-sign", doctor.getSignatureFieldId());
        assertEquals("Médico", doctor.getSignatureFieldLabel());
        assertEquals(SignatureDocumentType.MEDICAL_HISTORY, doctor.getDocumentType());
        assertEquals(DocumentSignatureStatus.ACTIVE, doctor.getStatus());
        assertEquals(historyId, doctor.getDocumentId());
        assertEquals(patientId, patient.getPatientId());
        assertEquals(clinicId, patient.getClinicId());
        assertEquals("192.0.2.2", doctor.getIpAddress());
        assertEquals("JUnit", doctor.getUserAgent());
        assertEquals(64, doctor.getSignatureImageHash().length());
        assertEquals(64, doctor.getDocumentHash().length());
        verify(signatures).supersedeActiveSignatures(SignatureDocumentType.MEDICAL_HISTORY, historyId, "doctor-sign");
        verify(signatures).supersedeActiveSignatures(SignatureDocumentType.MEDICAL_HISTORY, historyId, "patient-sign");
    }

    @Test
    void unchangedSignatureIsSupersededOnlyWhenOtherDocumentContentChanged() {
        String schema = "{\"elements\":[{\"id\":\"sign\",\"type\":\"signature_doctor\"}]}";
        when(templates.findByIdAndClinicId(templateId, clinicId)).thenReturn(Optional.of(template(schema)));
        String signature = "data:image/png;base64,c2ln";
        service.recordSignatures(history("{\"sign\":\"" + signature + "\",\"allergy\":\"pollen\"}"),
                "{\"sign\":\"" + signature + "\",\"allergy\":\"latex\"}", doctorId, "", null, null);
        verify(signatures).supersedeActiveSignatures(SignatureDocumentType.MEDICAL_HISTORY, historyId, "sign");
        verify(signatures, never()).save(org.mockito.ArgumentMatchers.any(DocumentSignature.class));
    }

    @Test
    void ignoresMissingTemplatesInvalidDocumentsAndUncapturedSignatures() {
        MedicalHistory history = history("{\"sign\":\"data:image/png;base64,abc\"}");
        when(templates.findByIdAndClinicId(templateId, clinicId)).thenReturn(Optional.empty());
        service.recordSignatures(history, null, doctorId, "Dr", null, null);
        verify(signatures, never()).save(org.mockito.ArgumentMatchers.any(DocumentSignature.class));

        when(templates.findByIdAndClinicId(templateId, clinicId)).thenReturn(Optional.of(template("not-json")));
        service.recordSignatures(history, null, doctorId, "Dr", null, null);
        verify(signatures, never()).supersedeActiveSignatures(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void fallsBackToDefaultNamesForBlankSigners() {
        String schema = "{\"elements\":[{\"id\":\"d\",\"type\":\"signature_doctor\"},"
                + "{\"id\":\"p\",\"type\":\"signature_patient\"}]}";
        when(templates.findByIdAndClinicId(templateId, clinicId)).thenReturn(Optional.of(template(schema)));
        service.recordSignatures(history("{\"d\":\"data:image/png;base64,ZA==\","
                + "\"p\":\"data:image/png;base64,cA==\"}"), null, doctorId, " ", null, null);
        ArgumentCaptor<DocumentSignature> saved = ArgumentCaptor.forClass(DocumentSignature.class);
        verify(signatures, org.mockito.Mockito.times(2)).save(saved.capture());
        assertTrue(saved.getAllValues().stream().anyMatch(item -> "Medico".equals(item.getSignerName())));
        assertTrue(saved.getAllValues().stream().anyMatch(item -> "Paciente".equals(item.getSignerName())));
        assertNotNull(saved.getAllValues().get(0).getSignedAt());
    }

    private MedicalHistory history(String answers) {
        return MedicalHistory.builder().id(historyId).patientId(patientId).clinicId(clinicId)
                .templateId(templateId).answersJson(answers).build();
    }

    private MedicalHistoryTemplate template(String schema) {
        return MedicalHistoryTemplate.builder().id(templateId).clinicId(clinicId).schemaJson(schema).build();
    }
}
