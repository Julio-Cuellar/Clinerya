package com.jclinical.records.infra.config;

import com.jclinical.records.domain.model.ClinicalNote;
import com.jclinical.records.domain.model.DocumentSignature;
import com.jclinical.records.domain.model.DocumentSignatureStatus;
import com.jclinical.records.domain.model.MedicalHistory;
import com.jclinical.records.domain.model.MedicalHistoryTemplate;
import com.jclinical.records.domain.model.MedicalHistoryVersion;
import com.jclinical.records.domain.model.NoteStatus;
import com.jclinical.records.domain.model.PrivacyConsent;
import com.jclinical.records.domain.model.Prescription;
import com.jclinical.records.domain.model.PrescriptionItem;
import com.jclinical.records.domain.model.PrescriptionStatus;
import com.jclinical.records.domain.model.RecordAccessLog;
import com.jclinical.records.domain.model.SignatureDocumentType;
import com.jclinical.records.domain.model.SignerType;
import com.jclinical.records.domain.model.VitalSigns;
import com.jclinical.records.infra.adapters.out.persistence.ClinicalNoteEntity;
import com.jclinical.records.infra.adapters.out.persistence.DocumentSignatureEntity;
import com.jclinical.records.infra.adapters.out.persistence.MedicalHistoryEntity;
import com.jclinical.records.infra.adapters.out.persistence.MedicalHistoryTemplateEntity;
import com.jclinical.records.infra.adapters.out.persistence.MedicalHistoryVersionEntity;
import com.jclinical.records.infra.adapters.out.persistence.PrescriptionEntity;
import com.jclinical.records.infra.adapters.out.persistence.PrivacyConsentEntity;
import com.jclinical.records.infra.adapters.out.persistence.RecordAccessLogEntity;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecordsDomainConfigMapperTest {

    private final RecordsDomainConfig config = new RecordsDomainConfig();
    private final UUID id = UUID.randomUUID();
    private final UUID clinicId = UUID.randomUUID();
    private final UUID patientId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final LocalDateTime now = LocalDateTime.now();

    @Test
    void mapsPrescriptionAndNestedItemsInBothDirectionsAndHandlesNullCollections() {
        PrescriptionItem item = PrescriptionItem.builder().id(UUID.randomUUID()).medicationName("Ibuprofeno")
                .dosage("400 mg").frequency("cada 8 h").duration("3 días").instructions("comida").build();
        Prescription domain = Prescription.builder().id(id).clinicId(clinicId).patientId(patientId).doctorId(userId)
                .notes("nota").status(PrescriptionStatus.ISSUED).items(List.of(item)).createdAt(now).updatedAt(now).build();
        var mapper = config.prescriptionMapper();
        PrescriptionEntity entity = mapper.toEntity(domain);
        assertEquals("ISSUED", entity.getStatus());
        assertEquals("Ibuprofeno", entity.getItems().getFirst().getMedicationName());
        assertEquals(entity, entity.getItems().getFirst().getPrescription());
        Prescription mapped = mapper.toDomain(entity);
        assertEquals(PrescriptionStatus.ISSUED, mapped.getStatus());
        assertEquals(id, mapped.getItems().getFirst().getPrescriptionId());
        assertEquals("comida", mapped.getItems().getFirst().getInstructions());
        assertNull(mapper.toEntity(null));
        assertNull(mapper.toDomain(null));
        Prescription noItems = mapper.toDomain(PrescriptionEntity.builder().id(id).status(null).items(null).build());
        assertTrue(noItems.getItems().isEmpty());
        assertNull(noItems.getStatus());
        assertTrue(mapper.toEntity(Prescription.builder().items(null).build()).getItems().isEmpty());
    }

    @Test
    void mapsMedicalHistoryAndTemplate() {
        var templateMapper = config.medicalHistoryTemplateMapper();
        MedicalHistoryTemplate template = MedicalHistoryTemplate.builder().id(id).clinicId(clinicId).name("General")
                .description("desc").schemaJson("{}").active(true).createdAt(now).updatedAt(now).build();
        MedicalHistoryTemplateEntity templateEntity = templateMapper.toEntity(template);
        assertEquals("General", templateEntity.getName());
        assertTrue(templateMapper.toDomain(templateEntity).isActive());
        assertNull(templateMapper.toEntity(null));
        assertNull(templateMapper.toDomain(null));

        var historyMapper = config.medicalHistoryMapper();
        MedicalHistory history = MedicalHistory.builder().id(id).patientId(patientId).clinicId(clinicId)
                .templateId(template.getId()).answersJson("{\"a\":1}").version(3).createdAt(now).updatedAt(now).build();
        MedicalHistoryEntity historyEntity = historyMapper.toEntity(history);
        assertEquals(3, historyEntity.getVersion());
        assertEquals("{\"a\":1}", historyMapper.toDomain(historyEntity).getAnswersJson());
        assertNull(historyMapper.toEntity(null));
        assertNull(historyMapper.toDomain(null));
    }

    @Test
    void mapsClinicalNoteVitalSignsAndNullAndBlankStatuses() {
        var mapper = config.clinicalNoteMapper();
        VitalSigns vitals = new VitalSigns(36.7, "120/80", 72, 16, 68.5, 1.7, 23.7, 98);
        ClinicalNote note = ClinicalNote.builder().id(id).clinicId(clinicId).patientId(patientId).doctorId(userId)
                .subjective("S").objective("O").vitalSigns(vitals).assessment("A").plan("P")
                .status(NoteStatus.SIGNED).signedByUserId(userId).signedAt(now).documentHash("hash").createdAt(now).updatedAt(now).build();
        ClinicalNoteEntity entity = mapper.toEntity(note);
        assertEquals(36.7, entity.getVitalTemp());
        assertEquals(23.7, entity.getVitalBmi());
        ClinicalNote mapped = mapper.toDomain(entity);
        assertEquals(NoteStatus.SIGNED, mapped.getStatus());
        assertEquals(98, mapped.getVitalSigns().oxygenSaturation());
        assertEquals("120/80", mapped.getVitalSigns().bloodPressure());
        assertNull(mapper.toEntity(null));
        assertNull(mapper.toDomain(null));
        assertEquals(null, mapper.toEntity(ClinicalNote.builder().status(null).build()).getStatus());
        assertEquals(null, mapper.toDomain(ClinicalNoteEntity.builder().status(" ").build()).getStatus());
        assertNull(mapper.toDomain(ClinicalNoteEntity.builder().status(null).build()).getStatus());
        assertNull(mapper.toEntity(ClinicalNote.builder().vitalSigns(null).build()).getVitalTemp());
    }

    @Test
    void mapsSignaturesAuditLogsHistoryVersionsAndPrivacyConsents() {
        var signatureMapper = config.documentSignatureMapper();
        DocumentSignature signature = DocumentSignature.builder().id(id).documentType(SignatureDocumentType.MEDICAL_HISTORY)
                .documentId(UUID.randomUUID()).clinicId(clinicId).patientId(patientId).signerType(SignerType.DOCTOR)
                .signerUserId(userId).signerName("Dr").signatureFieldId("sign").signatureFieldLabel("Firma")
                .signatureImageHash("sigHash").documentHash("docHash").ipAddress("127.0.0.1").userAgent("test")
                .status(DocumentSignatureStatus.ACTIVE).signedAt(now).createdAt(now).build();
        DocumentSignatureEntity signatureEntity = signatureMapper.toEntity(signature);
        assertEquals("MEDICAL_HISTORY", signatureEntity.getDocumentType());
        assertEquals(SignerType.DOCTOR, signatureMapper.toDomain(signatureEntity).getSignerType());
        assertNull(signatureMapper.toEntity(null));
        assertNull(signatureMapper.toDomain(null));

        var logMapper = config.recordAccessLogMapper();
        RecordAccessLog log = RecordAccessLog.builder().id(id).clinicId(clinicId).patientId(patientId).userId(userId)
                .userName("Dr").resourceType("NOTE").resourceId(UUID.randomUUID()).actionType("READ")
                .ipAddress("127.0.0.1").userAgent("test").createdAt(now).build();
        RecordAccessLogEntity logEntity = logMapper.toEntity(log);
        assertEquals("READ", logMapper.toDomain(logEntity).getActionType());
        assertNull(logMapper.toEntity(null));
        assertNull(logMapper.toDomain(null));

        var versionMapper = config.medicalHistoryVersionMapper();
        MedicalHistoryVersion version = MedicalHistoryVersion.builder().id(id).medicalHistoryId(UUID.randomUUID())
                .version(2).answersJson("{}").changedByUserId(userId).changedByUserName("Dr")
                .ipAddress("127.0.0.1").userAgent("test").createdAt(now).build();
        MedicalHistoryVersionEntity versionEntity = versionMapper.toEntity(version);
        assertEquals(2, versionMapper.toDomain(versionEntity).getVersion());
        assertNull(versionMapper.toEntity(null));
        assertNull(versionMapper.toDomain(null));

        var consentMapper = config.privacyConsentMapper();
        PrivacyConsent consent = PrivacyConsent.builder().id(id).clinicId(clinicId).patientId(patientId)
                .privacyNoticeText("notice").documentHash("hash").signerName("Ana").signatureImage("image")
                .signatureImageHash("sig").ipAddress("127.0.0.1").userAgent("test").signedAt(now).createdAt(now).build();
        PrivacyConsentEntity consentEntity = consentMapper.toEntity(consent);
        PrivacyConsent mapped = consentMapper.toDomain(consentEntity);
        assertEquals("notice", mapped.getPrivacyNoticeText());
        assertEquals("sig", mapped.getSignatureImageHash());
        assertNull(consentMapper.toEntity(null));
        assertNull(consentMapper.toDomain(null));
    }
}
