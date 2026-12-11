package com.jclinical.records.infra.config;

import com.jclinical.core.security.PatientAccessAuthorizationPort;
import com.jclinical.records.domain.ports.out.ClinicalNoteAddendumRepositoryPort;
import com.jclinical.records.domain.ports.out.ClinicalNoteDiagnosisRepositoryPort;
import com.jclinical.records.domain.ports.out.ClinicalNoteRepositoryPort;
import com.jclinical.records.domain.ports.out.ClinicLookupPort;
import com.jclinical.records.domain.ports.out.DocumentSignatureRepositoryPort;
import com.jclinical.records.domain.ports.out.Icd10CatalogRepositoryPort;
import com.jclinical.records.domain.ports.out.MedicalHistoryRepositoryPort;
import com.jclinical.records.domain.ports.out.MedicalHistoryTemplateRepositoryPort;
import com.jclinical.records.domain.ports.out.MedicalHistoryVersionRepositoryPort;
import com.jclinical.records.domain.ports.out.PatientAllergyRepositoryPort;
import com.jclinical.records.domain.ports.out.PatientClinicalReviewRepositoryPort;
import com.jclinical.records.domain.ports.out.PatientConditionRepositoryPort;
import com.jclinical.records.domain.ports.out.PatientLookupPort;
import com.jclinical.records.domain.ports.out.PatientMedicationRepositoryPort;
import com.jclinical.records.domain.ports.out.PatientValidatorPort;
import com.jclinical.records.domain.ports.out.PrescriptionRepositoryPort;
import com.jclinical.records.domain.ports.out.PrivacyConsentRepositoryPort;
import com.jclinical.records.domain.ports.out.RecordAccessLogOutboxPort;
import com.jclinical.records.domain.ports.out.RecordAccessLogRepositoryPort;
import com.jclinical.records.domain.ports.out.ShareVerificationNotifierPort;
import com.jclinical.records.domain.ports.out.SharedStudyLookupPort;
import com.jclinical.records.domain.ports.out.TemplateClinicalDataSyncPort;
import com.jclinical.records.domain.ports.out.TemporaryRecordShareRepositoryPort;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;

class RecordsDomainConfigServicesTest {

    private final RecordsDomainConfig config = new RecordsDomainConfig();

    @Test
    void constructsDomainServiceBeansFromTheirPorts() {
        PatientValidatorPort patientValidator = mock(PatientValidatorPort.class);
        PatientAccessAuthorizationPort access = mock(PatientAccessAuthorizationPort.class);
        MedicalHistoryTemplateRepositoryPort templates = mock(MedicalHistoryTemplateRepositoryPort.class);
        ClinicalNoteRepositoryPort notes = mock(ClinicalNoteRepositoryPort.class);
        Icd10CatalogRepositoryPort icd10 = mock(Icd10CatalogRepositoryPort.class);
        MedicalHistoryRepositoryPort histories = mock(MedicalHistoryRepositoryPort.class);
        MedicalHistoryVersionRepositoryPort versions = mock(MedicalHistoryVersionRepositoryPort.class);
        TemplateClinicalDataSyncPort clinicalSync = mock(TemplateClinicalDataSyncPort.class);
        PrescriptionRepositoryPort prescriptions = mock(PrescriptionRepositoryPort.class);

        assertNotNull(config.prescriptionService(prescriptions, patientValidator, access));
        assertNotNull(config.historyTemplateService(templates));
        assertNotNull(config.medicalHistoryService(histories, templates, patientValidator, access, versions, clinicalSync));
        assertNotNull(config.clinicalNoteService(notes, patientValidator, access,
                mock(DocumentSignatureRepositoryPort.class), mock(ClinicalNoteAddendumRepositoryPort.class),
                mock(ClinicalNoteDiagnosisRepositoryPort.class), icd10,
                mock(com.jclinical.records.domain.ports.out.StaffDirectoryPort.class)));
        assertNotNull(config.icd10CatalogService(icd10));
        assertNotNull(config.temporaryRecordShareService(
                mock(TemporaryRecordShareRepositoryPort.class), notes, mock(PatientLookupPort.class),
                mock(ClinicLookupPort.class), access, mock(RecordAccessLogOutboxPort.class), histories,
                templates, prescriptions, mock(SharedStudyLookupPort.class), mock(ShareVerificationNotifierPort.class)));
        assertNotNull(config.recordAccessLogService(mock(RecordAccessLogRepositoryPort.class),
                mock(RecordAccessLogOutboxPort.class), patientValidator, access));
        assertNotNull(config.privacyConsentService(mock(PrivacyConsentRepositoryPort.class), patientValidator, access));
        assertNotNull(config.patientClinicalSummaryService(mock(PatientAllergyRepositoryPort.class),
                mock(PatientConditionRepositoryPort.class), mock(PatientMedicationRepositoryPort.class),
                mock(PatientClinicalReviewRepositoryPort.class), patientValidator, access,
                mock(PatientLookupPort.class), notes));
    }
}
