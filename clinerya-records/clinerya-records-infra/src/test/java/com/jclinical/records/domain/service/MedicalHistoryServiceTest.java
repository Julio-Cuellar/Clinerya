package com.jclinical.records.domain.service;

import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.core.security.PatientAccessAuthorizationPort;
import com.jclinical.core.security.PatientAccessAuthorizationPort.AccessDecision;
import com.jclinical.core.security.PatientAccessAuthorizationPort.AccessLevel;
import com.jclinical.records.domain.model.MedicalHistory;
import com.jclinical.records.domain.model.MedicalHistoryTemplate;
import com.jclinical.records.domain.model.MedicalHistoryVersion;
import com.jclinical.records.domain.ports.in.ManageMedicalHistoryUseCase.SaveHistoryCommand;
import com.jclinical.records.domain.ports.out.MedicalHistoryRepositoryPort;
import com.jclinical.records.domain.ports.out.MedicalHistoryTemplateRepositoryPort;
import com.jclinical.records.domain.ports.out.MedicalHistoryVersionRepositoryPort;
import com.jclinical.records.domain.ports.out.PatientValidatorPort;
import com.jclinical.records.domain.ports.out.TemplateClinicalDataSyncPort;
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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MedicalHistoryServiceTest {

    @Mock private MedicalHistoryRepositoryPort historyRepository;
    @Mock private MedicalHistoryTemplateRepositoryPort templateRepository;
    @Mock private PatientValidatorPort patientValidator;
    @Mock private PatientAccessAuthorizationPort accessAuthorization;
    @Mock private MedicalHistoryVersionRepositoryPort versionRepository;
    @Mock private TemplateClinicalDataSyncPort clinicalDataSync;

    private MedicalHistoryService service;

    private final UUID clinicId = UUID.randomUUID();
    private final UUID patientId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final UUID templateId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = new MedicalHistoryService(historyRepository, templateRepository, patientValidator,
                accessAuthorization, versionRepository, clinicalDataSync);
    }

    private void givenAccess(AccessLevel level) {
        when(patientValidator.existsByIdAndClinicId(patientId, clinicId)).thenReturn(true);
        when(accessAuthorization.resolveAccess(userId, clinicId, patientId)).thenReturn(new AccessDecision(level, false));
    }

    private SaveHistoryCommand command(String changedBy) {
        return new SaveHistoryCommand(templateId, "{\"alergias\":\"ninguna\"}", changedBy, "10.0.0.1", "JUnit");
    }

    private MedicalHistoryTemplate template() {
        return MedicalHistoryTemplate.builder().id(templateId).clinicId(clinicId).schemaJson("{\"fields\":[]}").build();
    }

    // ---------- autorizacion de lectura ----------

    @Test
    void readOperationsRejectPatientOutsideClinic() {
        when(patientValidator.existsByIdAndClinicId(patientId, clinicId)).thenReturn(false);

        assertThrows(IllegalArgumentException.class,
                () -> service.getMedicalHistories(patientId, clinicId, userId));
        assertThrows(IllegalArgumentException.class,
                () -> service.getMedicalHistoryByTemplate(patientId, templateId, clinicId, userId));

        verifyNoInteractions(accessAuthorization, historyRepository);
    }

    @Test
    void readOperationsRejectUsersWithoutAccess() {
        givenAccess(AccessLevel.NONE);

        assertThrows(ClinicAccessDeniedException.class, () -> service.getMedicalHistories(patientId, clinicId, userId));
        assertThrows(ClinicAccessDeniedException.class,
                () -> service.getMedicalHistoryVersions(patientId, templateId, clinicId, userId));
        assertThrows(ClinicAccessDeniedException.class,
                () -> service.getMedicalHistoryVersion(patientId, templateId, 1, clinicId, userId));

        verifyNoInteractions(historyRepository, versionRepository);
    }

    @Test
    void readOnlyAccessIsEnoughToReadHistories() {
        givenAccess(AccessLevel.READ_ONLY);
        List<MedicalHistory> histories = List.of(MedicalHistory.builder().id(UUID.randomUUID()).build());
        when(historyRepository.findByPatientIdAndClinicId(patientId, clinicId)).thenReturn(histories);

        assertSame(histories, service.getMedicalHistories(patientId, clinicId, userId));
    }

    @Test
    void getByTemplateReturnsEmptyWhenNothingWasSaved() {
        givenAccess(AccessLevel.READ_ONLY);
        when(historyRepository.findByPatientIdAndTemplateIdAndClinicId(patientId, templateId, clinicId))
                .thenReturn(Optional.empty());

        assertTrue(service.getMedicalHistoryByTemplate(patientId, templateId, clinicId, userId).isEmpty());
    }

    // ---------- guardar ----------

    @Test
    void saveRejectsReadOnlyAndCommentAccess() {
        when(patientValidator.existsByIdAndClinicId(patientId, clinicId)).thenReturn(true);
        when(accessAuthorization.resolveAccess(userId, clinicId, patientId))
                .thenReturn(new AccessDecision(AccessLevel.READ_ONLY, false))
                .thenReturn(new AccessDecision(AccessLevel.COMMENT, false));

        assertThrows(ClinicAccessDeniedException.class,
                () -> service.saveMedicalHistory(patientId, clinicId, command("Dra"), userId));
        assertThrows(ClinicAccessDeniedException.class,
                () -> service.saveMedicalHistory(patientId, clinicId, command("Dra"), userId));

        verify(historyRepository, never()).save(any());
    }

    @Test
    void saveRejectsTemplateOfAnotherClinic() {
        givenAccess(AccessLevel.READ_WRITE);
        when(templateRepository.findByIdAndClinicId(templateId, clinicId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class,
                () -> service.saveMedicalHistory(patientId, clinicId, command("Dra"), userId));

        verify(historyRepository, never()).save(any());
        verifyNoInteractions(clinicalDataSync);
    }

    @Test
    void saveCreatesFirstVersionSnapshotAndSyncsClinicalData() {
        givenAccess(AccessLevel.READ_WRITE);
        when(templateRepository.findByIdAndClinicId(templateId, clinicId)).thenReturn(Optional.of(template()));
        when(historyRepository.findByPatientIdAndTemplateIdAndClinicId(patientId, templateId, clinicId))
                .thenReturn(Optional.empty());
        when(historyRepository.save(any(MedicalHistory.class))).thenAnswer(inv -> inv.getArgument(0));

        MedicalHistory saved = service.saveMedicalHistory(patientId, clinicId, command("Dra. Perez"), userId);

        assertEquals(1, saved.getVersion());
        assertEquals(patientId, saved.getPatientId());
        assertEquals(clinicId, saved.getClinicId());
        assertEquals(templateId, saved.getTemplateId());

        ArgumentCaptor<MedicalHistoryVersion> versionCaptor = ArgumentCaptor.forClass(MedicalHistoryVersion.class);
        verify(versionRepository).save(versionCaptor.capture());
        MedicalHistoryVersion snapshot = versionCaptor.getValue();
        assertEquals(saved.getId(), snapshot.getMedicalHistoryId());
        assertEquals(1, snapshot.getVersion());
        assertEquals("{\"alergias\":\"ninguna\"}", snapshot.getAnswersJson());
        assertEquals(userId, snapshot.getChangedByUserId());
        assertEquals("Dra. Perez", snapshot.getChangedByUserName());
        assertEquals("10.0.0.1", snapshot.getIpAddress());
        assertEquals("JUnit", snapshot.getUserAgent());

        verify(clinicalDataSync).sync(clinicId, patientId, "{\"fields\":[]}", "{\"alergias\":\"ninguna\"}",
                userId, "Dra. Perez");
    }

    @Test
    void saveIncrementsVersionOfExistingHistory() {
        givenAccess(AccessLevel.READ_WRITE);
        MedicalHistory existing = MedicalHistory.builder().id(UUID.randomUUID()).patientId(patientId).clinicId(clinicId)
                .templateId(templateId).answersJson("{}").version(3).build();
        when(templateRepository.findByIdAndClinicId(templateId, clinicId)).thenReturn(Optional.of(template()));
        when(historyRepository.findByPatientIdAndTemplateIdAndClinicId(patientId, templateId, clinicId))
                .thenReturn(Optional.of(existing));
        when(historyRepository.save(existing)).thenReturn(existing);

        MedicalHistory saved = service.saveMedicalHistory(patientId, clinicId, command("Dra"), userId);

        assertSame(existing, saved);
        assertEquals(4, saved.getVersion());
        assertEquals("{\"alergias\":\"ninguna\"}", saved.getAnswersJson());
        ArgumentCaptor<MedicalHistoryVersion> versionCaptor = ArgumentCaptor.forClass(MedicalHistoryVersion.class);
        verify(versionRepository).save(versionCaptor.capture());
        assertEquals(4, versionCaptor.getValue().getVersion());
    }

    @Test
    void saveUsesDefaultAuthorNameWhenNoneIsGiven() {
        givenAccess(AccessLevel.READ_WRITE);
        when(templateRepository.findByIdAndClinicId(templateId, clinicId)).thenReturn(Optional.of(template()));
        when(historyRepository.findByPatientIdAndTemplateIdAndClinicId(patientId, templateId, clinicId))
                .thenReturn(Optional.empty());
        when(historyRepository.save(any(MedicalHistory.class))).thenAnswer(inv -> inv.getArgument(0));

        service.saveMedicalHistory(patientId, clinicId, command(null), userId);

        ArgumentCaptor<MedicalHistoryVersion> versionCaptor = ArgumentCaptor.forClass(MedicalHistoryVersion.class);
        verify(versionRepository).save(versionCaptor.capture());
        assertEquals("Médico", versionCaptor.getValue().getChangedByUserName());
        verify(clinicalDataSync).sync(clinicId, patientId, "{\"fields\":[]}", "{\"alergias\":\"ninguna\"}",
                userId, "Médico");
    }

    // ---------- versiones ----------

    @Test
    void getVersionsReturnsEmptyListWhenHistoryDoesNotExist() {
        givenAccess(AccessLevel.READ_ONLY);
        when(historyRepository.findByPatientIdAndTemplateIdAndClinicId(patientId, templateId, clinicId))
                .thenReturn(Optional.empty());

        assertTrue(service.getMedicalHistoryVersions(patientId, templateId, clinicId, userId).isEmpty());
        verifyNoInteractions(versionRepository);
    }

    @Test
    void getVersionsReturnsHistoryVersionsNewestFirst() {
        givenAccess(AccessLevel.READ_ONLY);
        UUID historyId = UUID.randomUUID();
        when(historyRepository.findByPatientIdAndTemplateIdAndClinicId(patientId, templateId, clinicId))
                .thenReturn(Optional.of(MedicalHistory.builder().id(historyId).build()));
        List<MedicalHistoryVersion> versions = List.of(
                MedicalHistoryVersion.builder().version(2).build(), MedicalHistoryVersion.builder().version(1).build());
        when(versionRepository.findByMedicalHistoryIdOrderByVersionDesc(historyId)).thenReturn(versions);

        assertSame(versions, service.getMedicalHistoryVersions(patientId, templateId, clinicId, userId));
    }

    @Test
    void getSingleVersionReturnsEmptyWhenHistoryDoesNotExist() {
        givenAccess(AccessLevel.READ_ONLY);
        when(historyRepository.findByPatientIdAndTemplateIdAndClinicId(patientId, templateId, clinicId))
                .thenReturn(Optional.empty());

        assertTrue(service.getMedicalHistoryVersion(patientId, templateId, 2, clinicId, userId).isEmpty());
    }

    @Test
    void getSingleVersionLooksUpTheRequestedVersionNumber() {
        givenAccess(AccessLevel.READ_ONLY);
        UUID historyId = UUID.randomUUID();
        MedicalHistoryVersion version = MedicalHistoryVersion.builder().version(2).build();
        when(historyRepository.findByPatientIdAndTemplateIdAndClinicId(patientId, templateId, clinicId))
                .thenReturn(Optional.of(MedicalHistory.builder().id(historyId).build()));
        when(versionRepository.findByMedicalHistoryIdAndVersion(historyId, 2)).thenReturn(Optional.of(version));

        assertEquals(Optional.of(version),
                service.getMedicalHistoryVersion(patientId, templateId, 2, clinicId, userId));
    }
}
