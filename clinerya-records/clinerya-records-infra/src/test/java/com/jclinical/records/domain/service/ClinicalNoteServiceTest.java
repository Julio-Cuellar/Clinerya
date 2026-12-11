package com.jclinical.records.domain.service;

import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.records.domain.model.ClinicalNote;
import com.jclinical.records.domain.model.ClinicalNoteAddendum;
import com.jclinical.records.domain.model.ClinicalNoteDiagnosis;
import com.jclinical.records.domain.model.DiagnosisKind;
import com.jclinical.records.domain.model.DocumentSignature;
import com.jclinical.records.domain.model.Icd10Code;
import com.jclinical.records.domain.model.NoteStatus;
import com.jclinical.records.domain.ports.in.ManageClinicalNoteUseCase.AddendumCommand;
import com.jclinical.records.domain.ports.in.ManageClinicalNoteUseCase.CreateNoteCommand;
import com.jclinical.records.domain.ports.in.ManageClinicalNoteUseCase.DiagnosisEntry;
import com.jclinical.records.domain.ports.in.ManageClinicalNoteUseCase.SignNoteCommand;
import com.jclinical.records.domain.ports.in.ManageClinicalNoteUseCase.UpdateNoteCommand;
import com.jclinical.records.domain.ports.out.ClinicalNoteAddendumRepositoryPort;
import com.jclinical.records.domain.ports.out.ClinicalNoteDiagnosisRepositoryPort;
import com.jclinical.records.domain.ports.out.ClinicalNoteRepositoryPort;
import com.jclinical.records.domain.ports.out.DocumentSignatureRepositoryPort;
import com.jclinical.records.domain.ports.out.Icd10CatalogRepositoryPort;
import com.jclinical.core.security.PatientAccessAuthorizationPort;
import com.jclinical.core.security.PatientAccessAuthorizationPort.AccessDecision;
import com.jclinical.core.security.PatientAccessAuthorizationPort.AccessLevel;
import com.jclinical.records.domain.ports.out.PatientValidatorPort;
import com.jclinical.records.domain.ports.out.StaffDirectoryPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ClinicalNoteServiceTest {

    @Mock private ClinicalNoteRepositoryPort noteRepository;
    @Mock private PatientValidatorPort patientValidator;
    @Mock private PatientAccessAuthorizationPort accessAuthorization;
    @Mock private DocumentSignatureRepositoryPort signatureRepository;
    @Mock private ClinicalNoteAddendumRepositoryPort addendumRepository;
    @Mock private ClinicalNoteDiagnosisRepositoryPort diagnosisRepository;
    @Mock private Icd10CatalogRepositoryPort icd10CatalogRepository;
    @Mock private StaffDirectoryPort staffDirectory;

    private ClinicalNoteService service;

    private final UUID clinicId = UUID.randomUUID();
    private final UUID patientId = UUID.randomUUID();
    private final UUID noteId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = new ClinicalNoteService(noteRepository, patientValidator, accessAuthorization,
                signatureRepository, addendumRepository, diagnosisRepository, icd10CatalogRepository, staffDirectory);
    }

    private void grant(AccessLevel level) {
        when(patientValidator.existsByIdAndClinicId(patientId, clinicId)).thenReturn(true);
        when(accessAuthorization.resolveAccess(userId, clinicId, patientId))
                .thenReturn(new AccessDecision(level, false));
    }

    private void activeDoctor(UUID doctorId) {
        lenient().when(staffDirectory.isActiveStaff(doctorId, clinicId)).thenReturn(true);
    }

    private ClinicalNote note(NoteStatus status) {
        return ClinicalNote.builder()
                .id(noteId).patientId(patientId).clinicId(clinicId).doctorId(UUID.randomUUID())
                .assessment("Dx").plan("Plan").status(status)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now())
                .build();
    }

    private AddendumCommand cmd(String content) {
        return new AddendumCommand(content, "Dra. Ruiz", "10.0.0.1", "JUnit");
    }

    @Test
    void createsAndUpdatesDraftWithCalculatedVitalSigns() {
        grant(AccessLevel.READ_WRITE);
        when(noteRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        UUID doctorId = UUID.randomUUID();
        activeDoctor(doctorId);
        CreateNoteCommand create = new CreateNoteCommand("Subjetivo", "Objetivo", 37.2, "120/80", 72, 16,
                70.0, 1.75, 98, "Valoración", "Seguimiento", null);

        ClinicalNote created = service.createClinicalNote(patientId, clinicId, doctorId, create, userId);

        assertThat(created.getDoctorId()).isEqualTo(doctorId);
        assertThat(created.getStatus()).isEqualTo(NoteStatus.DRAFT);
        assertThat(created.getVitalSigns().bmi()).isEqualTo(22.86);
        assertThat(created.getVitalSigns().oxygenSaturation()).isEqualTo(98);
        UpdateNoteCommand update = new UpdateNoteCommand("Subjetivo actualizado", "Objetivo", null, null,
                null, null, 60.0, null, null, "Dx actualizado", "Plan actualizado");
        when(noteRepository.findByIdAndPatientIdAndClinicId(created.getId(), patientId, clinicId))
                .thenReturn(Optional.of(created));

        ClinicalNote updated = service.updateClinicalNote(created.getId(), patientId, clinicId, update, userId);

        assertThat(updated.getSubjective()).isEqualTo("Subjetivo actualizado");
        assertThat(updated.getVitalSigns().bmi()).isNull();
        assertThat(updated.getAssessment()).isEqualTo("Dx actualizado");
        assertThat(updated.getPlan()).isEqualTo("Plan actualizado");
    }

    @Test
    void recordsExternalAuthorAndSupportsReadOnlyQueries() {
        when(patientValidator.existsByIdAndClinicId(patientId, clinicId)).thenReturn(true);
        when(accessAuthorization.resolveAccess(userId, clinicId, patientId))
                .thenReturn(new AccessDecision(AccessLevel.READ_WRITE, true));
        when(noteRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        UUID externalDoctorId = UUID.randomUUID();
        activeDoctor(externalDoctorId);
        ClinicalNote external = service.createClinicalNote(patientId, clinicId, externalDoctorId,
                new CreateNoteCommand(null, null, null, null, null, null, null, null, null, null, null, NoteStatus.SIGNED),
                userId);

        assertThat(external.getAuthoredByExternalUserId()).isEqualTo(userId);
        assertThat(external.getStatus()).isEqualTo(NoteStatus.SIGNED);
        when(accessAuthorization.resolveAccess(userId, clinicId, patientId))
                .thenReturn(new AccessDecision(AccessLevel.READ_ONLY, false));
        when(noteRepository.findByIdAndPatientIdAndClinicId(noteId, patientId, clinicId))
                .thenReturn(Optional.empty());
        when(noteRepository.findByPatientIdAndClinicIdOrderByCreatedAtDesc(patientId, clinicId))
                .thenReturn(List.of(external));

        assertThat(service.getClinicalNote(noteId, patientId, clinicId, userId)).isEmpty();
        assertThat(service.getClinicalNotesByPatient(patientId, clinicId, userId)).containsExactly(external);
        assertThatThrownBy(() -> service.updateClinicalNote(noteId, patientId, clinicId,
                new UpdateNoteCommand(null, null, null, null, null, null, null, null, null, null, null), userId))
                .isInstanceOf(ClinicAccessDeniedException.class);
    }

    @Test
    void addAddendumOnSignedNoteHashesAndRegistersSignature() {
        grant(AccessLevel.READ_WRITE);
        when(noteRepository.findByIdAndPatientIdAndClinicId(noteId, patientId, clinicId))
                .thenReturn(Optional.of(note(NoteStatus.SIGNED)));
        when(addendumRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ClinicalNoteAddendum result = service.addAddendum(noteId, patientId, clinicId, userId, cmd("  Corrige dosis  "));

        ArgumentCaptor<ClinicalNoteAddendum> captor = ArgumentCaptor.forClass(ClinicalNoteAddendum.class);
        verify(addendumRepository).save(captor.capture());
        ClinicalNoteAddendum saved = captor.getValue();
        assertThat(saved.getContent()).isEqualTo("Corrige dosis");
        assertThat(saved.getClinicalNoteId()).isEqualTo(noteId);
        assertThat(saved.getCreatedByUserId()).isEqualTo(userId);
        assertThat(saved.getCreatedByUserName()).isEqualTo("Dra. Ruiz");
        assertThat(saved.getIpAddress()).isEqualTo("10.0.0.1");
        assertThat(result.getId()).isEqualTo(saved.getId());

        ArgumentCaptor<DocumentSignature> sig = ArgumentCaptor.forClass(DocumentSignature.class);
        verify(signatureRepository).save(sig.capture());
        assertThat(sig.getValue().getDocumentId()).isEqualTo(saved.getId());
        assertThat(sig.getValue().getDocumentHash()).hasSize(64);
    }

    @Test
    void addAddendumRejectsDraftNote() {
        grant(AccessLevel.READ_WRITE);
        when(noteRepository.findByIdAndPatientIdAndClinicId(noteId, patientId, clinicId))
                .thenReturn(Optional.of(note(NoteStatus.DRAFT)));

        assertThatThrownBy(() -> service.addAddendum(noteId, patientId, clinicId, userId, cmd("algo")))
                .isInstanceOf(IllegalStateException.class);
        verify(addendumRepository, never()).save(any());
        verifyNoInteractions(signatureRepository);
    }

    @Test
    void addAddendumRejectsBlankBody() {
        grant(AccessLevel.READ_WRITE);

        assertThatThrownBy(() -> service.addAddendum(noteId, patientId, clinicId, userId, cmd("   ")))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(addendumRepository, signatureRepository);
    }

    @Test
    void addAddendumDeniedWithoutWriteAccess() {
        grant(AccessLevel.READ_ONLY);

        assertThatThrownBy(() -> service.addAddendum(noteId, patientId, clinicId, userId, cmd("algo")))
                .isInstanceOf(ClinicAccessDeniedException.class);
        verifyNoInteractions(addendumRepository, signatureRepository);
    }

    @Test
    void signClinicalNoteWithoutDiagnosesHashesAndSavesNothingExtra() {
        grant(AccessLevel.READ_WRITE);
        when(noteRepository.findByIdAndPatientIdAndClinicId(noteId, patientId, clinicId))
                .thenReturn(Optional.of(note(NoteStatus.DRAFT)));
        when(noteRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ClinicalNote signed = service.signClinicalNote(noteId, patientId, clinicId, userId,
                new SignNoteCommand("Dra. Ruiz", "10.0.0.1", "JUnit", null));

        assertThat(signed.isSigned()).isTrue();
        assertThat(signed.getDocumentHash()).hasSize(64);
        verifyNoInteractions(diagnosisRepository);
        verify(signatureRepository).save(any());
    }

    @Test
    void signClinicalNoteValidatesAndPersistsDiagnoses() {
        grant(AccessLevel.READ_WRITE);
        when(noteRepository.findByIdAndPatientIdAndClinicId(noteId, patientId, clinicId))
                .thenReturn(Optional.of(note(NoteStatus.DRAFT)));
        when(noteRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(icd10CatalogRepository.findByCode("K04.0"))
                .thenReturn(Optional.of(Icd10Code.builder().code("K04.0").description("Pulpitis").billable(true).build()));
        when(diagnosisRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));

        service.signClinicalNote(noteId, patientId, clinicId, userId,
                new SignNoteCommand("Dra. Ruiz", "10.0.0.1", "JUnit",
                        List.of(new DiagnosisEntry("k04.0", DiagnosisKind.PRIMARY))));

        ArgumentCaptor<List<ClinicalNoteDiagnosis>> captor = ArgumentCaptor.forClass(List.class);
        verify(diagnosisRepository).saveAll(captor.capture());
        ClinicalNoteDiagnosis saved = captor.getValue().get(0);
        assertThat(saved.getIcd10Code()).isEqualTo("K04.0");
        assertThat(saved.getKind()).isEqualTo(DiagnosisKind.PRIMARY);
        assertThat(saved.getClinicalNoteId()).isEqualTo(noteId);
    }

    @Test
    void signClinicalNoteRejectsUnknownIcd10Code() {
        grant(AccessLevel.READ_WRITE);
        when(noteRepository.findByIdAndPatientIdAndClinicId(noteId, patientId, clinicId))
                .thenReturn(Optional.of(note(NoteStatus.DRAFT)));
        when(icd10CatalogRepository.findByCode("Z99.9")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.signClinicalNote(noteId, patientId, clinicId, userId,
                new SignNoteCommand("Dra. Ruiz", "10.0.0.1", "JUnit",
                        List.of(new DiagnosisEntry("Z99.9", DiagnosisKind.PRIMARY)))))
                .isInstanceOf(IllegalArgumentException.class);
        verify(noteRepository, never()).save(any());
        verifyNoInteractions(diagnosisRepository);
    }

    @Test
    void signClinicalNoteRejectsNonBillableIcd10Code() {
        grant(AccessLevel.READ_WRITE);
        when(noteRepository.findByIdAndPatientIdAndClinicId(noteId, patientId, clinicId))
                .thenReturn(Optional.of(note(NoteStatus.DRAFT)));
        when(icd10CatalogRepository.findByCode("A00"))
                .thenReturn(Optional.of(Icd10Code.builder().code("A00").description("Colera").billable(false).build()));

        assertThatThrownBy(() -> service.signClinicalNote(noteId, patientId, clinicId, userId,
                new SignNoteCommand("Dra. Ruiz", "10.0.0.1", "JUnit",
                        List.of(new DiagnosisEntry("A00", DiagnosisKind.PRIMARY)))))
                .isInstanceOf(IllegalArgumentException.class);
        verify(noteRepository, never()).save(any());
        verifyNoInteractions(diagnosisRepository);
    }

    @Test
    void signClinicalNoteRejectsMoreThanOnePrimaryDiagnosis() {
        grant(AccessLevel.READ_WRITE);
        when(noteRepository.findByIdAndPatientIdAndClinicId(noteId, patientId, clinicId))
                .thenReturn(Optional.of(note(NoteStatus.DRAFT)));

        assertThatThrownBy(() -> service.signClinicalNote(noteId, patientId, clinicId, userId,
                new SignNoteCommand("Dra. Ruiz", "10.0.0.1", "JUnit",
                        List.of(new DiagnosisEntry("K04.0", DiagnosisKind.PRIMARY),
                                new DiagnosisEntry("K02.9", DiagnosisKind.PRIMARY)))))
                .isInstanceOf(IllegalArgumentException.class);
        verify(noteRepository, never()).save(any());
        verifyNoInteractions(diagnosisRepository, icd10CatalogRepository);
    }

    @Test
    void getDiagnosesReturnsRepositoryListForExistingNote() {
        grant(AccessLevel.READ_ONLY);
        when(noteRepository.findByIdAndPatientIdAndClinicId(noteId, patientId, clinicId))
                .thenReturn(Optional.of(note(NoteStatus.SIGNED)));
        ClinicalNoteDiagnosis one = ClinicalNoteDiagnosis.builder().id(UUID.randomUUID()).clinicalNoteId(noteId).build();
        when(diagnosisRepository.findByClinicalNoteIdAndClinicId(noteId, clinicId)).thenReturn(List.of(one));

        assertThat(service.getDiagnoses(noteId, patientId, clinicId, userId)).containsExactly(one);
    }

    @Test
    void getAddendaReturnsRepositoryListForExistingNote() {
        grant(AccessLevel.READ_ONLY);
        when(noteRepository.findByIdAndPatientIdAndClinicId(noteId, patientId, clinicId))
                .thenReturn(Optional.of(note(NoteStatus.SIGNED)));
        ClinicalNoteAddendum one = ClinicalNoteAddendum.builder().id(UUID.randomUUID()).clinicalNoteId(noteId).build();
        when(addendumRepository.findByClinicalNoteIdAndClinicIdOrderByCreatedAtAsc(noteId, clinicId)).thenReturn(List.of(one));

        assertThat(service.getAddenda(noteId, patientId, clinicId, userId)).containsExactly(one);
    }

    // ---- CLINYA-96: validación de signos vitales, longitud de texto y médico responsable ----

    private CreateNoteCommand createWith(Double temperature, String bloodPressure, Integer heartRate,
                                         Integer respiratoryRate, Double weight, Double height,
                                         Integer oxygenSaturation) {
        return new CreateNoteCommand("S", "O", temperature, bloodPressure, heartRate, respiratoryRate,
                weight, height, oxygenSaturation, "A", "P", null);
    }

    private CreateNoteCommand createWithText(String subjective, String objective, String assessment, String plan) {
        return new CreateNoteCommand(subjective, objective, null, null, null, null, null, null, null,
                assessment, plan, null);
    }

    private UpdateNoteCommand updateWith(Double temperature, String bloodPressure, Integer heartRate,
                                         Integer respiratoryRate, Double weight, Double height,
                                         Integer oxygenSaturation) {
        return new UpdateNoteCommand("S", "O", temperature, bloodPressure, heartRate, respiratoryRate,
                weight, height, oxygenSaturation, "A", "P");
    }

    private ClinicalNote create(CreateNoteCommand command) {
        UUID doctorId = UUID.randomUUID();
        activeDoctor(doctorId);
        return service.createClinicalNote(patientId, clinicId, doctorId, command, userId);
    }

    private void expectCreateRejected(CreateNoteCommand command, String messagePart) {
        grant(AccessLevel.READ_WRITE);
        UUID doctorId = UUID.randomUUID();
        lenient().when(staffDirectory.isActiveStaff(doctorId, clinicId)).thenReturn(true);
        assertThatThrownBy(() -> service.createClinicalNote(patientId, clinicId, doctorId, command, userId))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(messagePart);
        verify(noteRepository, never()).save(any());
    }

    private void expectUpdateRejected(UpdateNoteCommand command, String messagePart) {
        grant(AccessLevel.READ_WRITE);
        lenient().when(noteRepository.findByIdAndPatientIdAndClinicId(noteId, patientId, clinicId))
                .thenReturn(Optional.of(note(NoteStatus.DRAFT)));
        assertThatThrownBy(() -> service.updateClinicalNote(noteId, patientId, clinicId, command, userId))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(messagePart);
        verify(noteRepository, never()).save(any());
    }

    @Test
    void rejectsTemperatureOutsideRangeOnCreate() {
        expectCreateRejected(createWith(99.0, null, null, null, null, null, null), "temperatura");
    }

    @Test
    void rejectsNegativeTemperatureOnCreate() {
        expectCreateRejected(createWith(-50.0, null, null, null, null, null, null), "temperatura");
    }

    @Test
    void temperatureBoundariesAreInclusive() {
        grant(AccessLevel.READ_WRITE);
        when(noteRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        assertThat(create(createWith(30.0, null, null, null, null, null, null)).getVitalSigns().temperature()).isEqualTo(30.0);
        assertThat(create(createWith(45.0, null, null, null, null, null, null)).getVitalSigns().temperature()).isEqualTo(45.0);
    }

    @Test
    void rejectsTemperatureJustOutsideBoundaries() {
        expectCreateRejected(createWith(29.9, null, null, null, null, null, null), "temperatura");
        expectCreateRejected(createWith(45.1, null, null, null, null, null, null), "temperatura");
    }

    @Test
    void rejectsHeartRateOutsideRangeAndAcceptsBoundaries() {
        expectCreateRejected(createWith(null, null, 5000, null, null, null, null), "frecuencia cardiaca");
        expectCreateRejected(createWith(null, null, 19, null, null, null, null), "frecuencia cardiaca");
        expectCreateRejected(createWith(null, null, 301, null, null, null, null), "frecuencia cardiaca");
        when(noteRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        assertThat(create(createWith(null, null, 20, null, null, null, null)).getVitalSigns().heartRate()).isEqualTo(20);
        assertThat(create(createWith(null, null, 300, null, null, null, null)).getVitalSigns().heartRate()).isEqualTo(300);
    }

    @Test
    void rejectsRespiratoryRateOutsideRangeAndAcceptsBoundaries() {
        expectCreateRejected(createWith(null, null, null, 4, null, null, null), "frecuencia respiratoria");
        expectCreateRejected(createWith(null, null, null, 81, null, null, null), "frecuencia respiratoria");
        when(noteRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        assertThat(create(createWith(null, null, null, 5, null, null, null)).getVitalSigns().respiratoryRate()).isEqualTo(5);
        assertThat(create(createWith(null, null, null, 80, null, null, null)).getVitalSigns().respiratoryRate()).isEqualTo(80);
    }

    @Test
    void rejectsOxygenSaturationOutsideRangeAndAcceptsBoundaries() {
        expectCreateRejected(createWith(null, null, null, null, null, null, 150), "saturación de oxígeno");
        expectCreateRejected(createWith(null, null, null, null, null, null, -1), "saturación de oxígeno");
        expectCreateRejected(createWith(null, null, null, null, null, null, 101), "saturación de oxígeno");
        when(noteRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        assertThat(create(createWith(null, null, null, null, null, null, 0)).getVitalSigns().oxygenSaturation()).isZero();
        assertThat(create(createWith(null, null, null, null, null, null, 100)).getVitalSigns().oxygenSaturation()).isEqualTo(100);
    }

    @Test
    void rejectsInvalidWeightAndAcceptsBoundary() {
        expectCreateRejected(createWith(null, null, null, null, -5.0, null, null), "peso");
        expectCreateRejected(createWith(null, null, null, null, 0.0, null, null), "peso");
        expectCreateRejected(createWith(null, null, null, null, 700.1, null, null), "peso");
        when(noteRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        assertThat(create(createWith(null, null, null, null, 700.0, null, null)).getVitalSigns().weight()).isEqualTo(700.0);
        assertThat(create(createWith(null, null, null, null, 0.5, null, null)).getVitalSigns().weight()).isEqualTo(0.5);
    }

    @Test
    void rejectsNonPositiveHeight() {
        expectCreateRejected(createWith(null, null, null, null, null, 0.0, null), "talla");
        expectCreateRejected(createWith(null, null, null, null, null, -1.7, null), "talla");
    }

    @Test
    void rejectsNonFiniteVitalSigns() {
        expectCreateRejected(createWith(Double.NaN, null, null, null, null, null, null), "temperatura");
        expectCreateRejected(createWith(null, null, null, null, Double.POSITIVE_INFINITY, null, null), "peso");
        expectCreateRejected(createWith(null, null, null, null, null, Double.NaN, null), "talla");
    }

    @Test
    void rejectsMalformedBloodPressureAndAcceptsExpectedFormat() {
        expectCreateRejected(createWith(null, "<script>", null, null, null, null, null), "presión arterial");
        expectCreateRejected(createWith(null, "alta", null, null, null, null, null), "presión arterial");
        expectCreateRejected(createWith(null, "12080", null, null, null, null, null), "presión arterial");
        when(noteRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        assertThat(create(createWith(null, "120/80", null, null, null, null, null)).getVitalSigns().bloodPressure())
                .isEqualTo("120/80");
        assertThat(create(createWith(null, "120 / 80 mmHg", null, null, null, null, null)).getVitalSigns().bloodPressure())
                .isEqualTo("120 / 80 mmHg");
    }

    @Test
    void blankBloodPressureIsTreatedAsNotInformed() {
        grant(AccessLevel.READ_WRITE);
        when(noteRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        assertThat(create(createWith(null, "  ", null, null, null, null, null)).getVitalSigns().bloodPressure())
                .isBlank();
    }

    @Test
    void allOptionalVitalSignsMayBeNull() {
        grant(AccessLevel.READ_WRITE);
        when(noteRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ClinicalNote created = create(createWith(null, null, null, null, null, null, null));

        assertThat(created.getVitalSigns().temperature()).isNull();
        assertThat(created.getVitalSigns().bmi()).isNull();
    }

    @Test
    void rejectsInvalidVitalSignsOnUpdate() {
        expectUpdateRejected(updateWith(99.0, null, null, null, null, null, null), "temperatura");
        expectUpdateRejected(updateWith(null, null, 5000, null, null, null, null), "frecuencia cardiaca");
        expectUpdateRejected(updateWith(null, null, null, 200, null, null, null), "frecuencia respiratoria");
        expectUpdateRejected(updateWith(null, null, null, null, null, null, 150), "saturación de oxígeno");
        expectUpdateRejected(updateWith(null, null, null, null, -1.0, null, null), "peso");
        expectUpdateRejected(updateWith(null, null, null, null, null, 0.0, null), "talla");
        expectUpdateRejected(updateWith(null, "abc", null, null, null, null, null), "presión arterial");
    }

    @Test
    void acceptsTextExactlyAtLimitOnCreateAndUpdate() {
        grant(AccessLevel.READ_WRITE);
        when(noteRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        String atLimit = "a".repeat(20_000);

        ClinicalNote created = create(createWithText(atLimit, atLimit, atLimit, atLimit));

        assertThat(created.getSubjective()).hasSize(20_000);
        when(noteRepository.findByIdAndPatientIdAndClinicId(noteId, patientId, clinicId))
                .thenReturn(Optional.of(created));
        ClinicalNote updated = service.updateClinicalNote(noteId, patientId, clinicId,
                new UpdateNoteCommand(atLimit, atLimit, null, null, null, null, null, null, null, atLimit, atLimit),
                userId);
        assertThat(updated.getPlan()).hasSize(20_000);
    }

    @Test
    void rejectsSubjectiveOverLimit() {
        String tooLong = "a".repeat(20_001);
        expectCreateRejected(createWithText(tooLong, null, null, null), "subjetivo");
    }

    @Test
    void rejectsObjectiveOverLimit() {
        String tooLong = "a".repeat(20_001);
        expectCreateRejected(createWithText(null, tooLong, null, null), "objetivo");
    }

    @Test
    void rejectsAssessmentOverLimit() {
        String tooLong = "a".repeat(20_001);
        expectCreateRejected(createWithText(null, null, tooLong, null), "análisis");
    }

    @Test
    void rejectsPlanOverLimit() {
        String tooLong = "a".repeat(20_001);
        expectCreateRejected(createWithText(null, null, null, tooLong), "plan");
    }

    @Test
    void rejectsOneMegabyteSubjectiveOnCreate() {
        expectCreateRejected(createWithText("x".repeat(1_048_576), null, null, null), "20000");
    }

    @Test
    void rejectsTextOverLimitOnUpdate() {
        String tooLong = "a".repeat(20_001);
        expectUpdateRejected(new UpdateNoteCommand(tooLong, null, null, null, null, null, null, null, null, null, null), "subjetivo");
        expectUpdateRejected(new UpdateNoteCommand(null, tooLong, null, null, null, null, null, null, null, null, null), "objetivo");
        expectUpdateRejected(new UpdateNoteCommand(null, null, null, null, null, null, null, null, null, tooLong, null), "análisis");
        expectUpdateRejected(new UpdateNoteCommand(null, null, null, null, null, null, null, null, null, null, tooLong), "plan");
    }

    @Test
    void rejectsDoctorThatIsNotActiveStaffOfTheClinic() {
        grant(AccessLevel.READ_WRITE);
        UUID unknownDoctor = UUID.randomUUID();
        when(staffDirectory.isActiveStaff(unknownDoctor, clinicId)).thenReturn(false);

        assertThatThrownBy(() -> service.createClinicalNote(patientId, clinicId, unknownDoctor,
                createWith(null, null, null, null, null, null, null), userId))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("médico responsable");
        verify(noteRepository, never()).save(any());
    }

    @Test
    void allowsNullDoctorWithoutConsultingStaffDirectory() {
        grant(AccessLevel.READ_WRITE);
        when(noteRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ClinicalNote created = service.createClinicalNote(patientId, clinicId, null,
                createWith(null, null, null, null, null, null, null), userId);

        assertThat(created.getDoctorId()).isNull();
        verifyNoInteractions(staffDirectory);
    }

    @Test
    void doesNotValidateWhenAccessIsDenied() {
        when(patientValidator.existsByIdAndClinicId(patientId, clinicId)).thenReturn(true);
        when(accessAuthorization.resolveAccess(userId, clinicId, patientId))
                .thenReturn(new AccessDecision(AccessLevel.READ_ONLY, false));

        assertThatThrownBy(() -> service.createClinicalNote(patientId, clinicId, UUID.randomUUID(),
                createWith(99.0, null, null, null, null, null, null), userId))
                .isInstanceOf(ClinicAccessDeniedException.class);
        verifyNoInteractions(staffDirectory);
    }
}
