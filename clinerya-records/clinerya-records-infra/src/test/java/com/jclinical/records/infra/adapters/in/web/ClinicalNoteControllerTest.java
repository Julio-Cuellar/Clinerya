package com.jclinical.records.infra.adapters.in.web;

import com.jclinical.records.domain.model.ClinicalNote;
import com.jclinical.records.domain.model.ClinicalNoteAddendum;
import com.jclinical.records.domain.model.ClinicalNoteDiagnosis;
import com.jclinical.records.domain.model.DiagnosisKind;
import com.jclinical.records.domain.model.NoteStatus;
import com.jclinical.records.domain.ports.in.ManageClinicalNoteUseCase;
import com.jclinical.records.domain.ports.in.ManageRecordAccessLogUseCase;
import com.jclinical.records.domain.ports.out.StaffDirectoryPort;
import com.jclinical.records.infra.adapters.in.web.dto.CreateClinicalNoteAddendumRequest;
import com.jclinical.records.infra.adapters.in.web.dto.CreateClinicalNoteRequest;
import com.jclinical.records.infra.adapters.in.web.dto.DiagnosisEntryRequest;
import com.jclinical.records.infra.adapters.in.web.dto.SignClinicalNoteRequest;
import com.jclinical.records.infra.adapters.in.web.dto.UpdateClinicalNoteRequest;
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

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.lenient;

@ExtendWith(MockitoExtension.class)
class ClinicalNoteControllerTest {

    @Mock ManageClinicalNoteUseCase noteUseCase;
    @Mock CurrentUserResolver currentUserResolver;
    @Mock ManageRecordAccessLogUseCase accessLogUseCase;
    @Mock StaffDirectoryPort staffDirectory;
    @Mock HttpServletRequest servletRequest;

    private ClinicalNoteController controller;
    private UUID userId;
    private UUID clinicId;
    private UUID patientId;
    private UUID noteId;

    @BeforeEach
    void setUp() {
        controller = new ClinicalNoteController(noteUseCase, currentUserResolver, accessLogUseCase, staffDirectory);
        userId = UUID.randomUUID();
        clinicId = UUID.randomUUID();
        patientId = UUID.randomUUID();
        noteId = UUID.randomUUID();
        when(currentUserResolver.getCurrentUser()).thenReturn(User.builder().id(userId).fullName(" Dra. Ana ")
                .email("ana@example.test").build());
        when(servletRequest.getRemoteAddr()).thenReturn("192.0.2.10");
        when(servletRequest.getHeader("User-Agent")).thenReturn("JUnit");
        lenient().when(staffDirectory.staffName(any(), any())).thenReturn(Optional.of("Dra. Ana"));
        lenient().when(staffDirectory.userName(any(), any())).thenReturn(Optional.empty());
    }

    @Test
    void createsListsAndLoadsNotesWithAccessLogs() {
        UUID doctorId = UUID.randomUUID();
        CreateClinicalNoteRequest request = new CreateClinicalNoteRequest(clinicId, doctorId, "S", "O", 36.5,
                "120/80", 70, 15, 60.0, 1.65, 98, "A", "P", NoteStatus.DRAFT);
        ClinicalNote note = note(NoteStatus.DRAFT, doctorId);
        when(noteUseCase.createClinicalNote(any(), any(), any(), any(), any())).thenReturn(note);
        when(noteUseCase.getClinicalNotesByPatient(patientId, clinicId, userId)).thenReturn(List.of(note));
        when(noteUseCase.getClinicalNote(noteId, patientId, clinicId, userId)).thenReturn(Optional.of(note), Optional.empty());

        var created = controller.createNote(patientId, request, servletRequest);
        var listed = controller.getNotes(patientId, clinicId, servletRequest);
        var found = controller.getNote(patientId, noteId, clinicId, servletRequest);
        var missing = controller.getNote(patientId, noteId, clinicId, servletRequest);

        assertEquals(HttpStatus.CREATED, created.getStatusCode());
        assertEquals("Dra. Ana", created.getBody().doctorName());
        assertEquals(1, listed.getBody().size());
        assertEquals(HttpStatus.OK, found.getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, missing.getStatusCode());
        verify(accessLogUseCase).logAccess(clinicId, patientId, userId, "Dra. Ana", "CLINICAL_NOTE", null,
                "READ", "192.0.2.10", "JUnit");
    }

    @Test
    void updatesSignsAndMapsDiagnosesForNullAndPopulatedRequests() {
        UpdateClinicalNoteRequest request = new UpdateClinicalNoteRequest(clinicId, "S2", "O2", null, null,
                null, null, null, null, null, "A2", "P2");
        ClinicalNote note = note(NoteStatus.SIGNED, UUID.randomUUID());
        when(noteUseCase.updateClinicalNote(any(), any(), any(), any(), any())).thenReturn(note);
        when(noteUseCase.signClinicalNote(any(), any(), any(), any(), any())).thenReturn(note);
        when(noteUseCase.getDiagnoses(noteId, patientId, clinicId, userId)).thenReturn(List.of(
                ClinicalNoteDiagnosis.builder().id(UUID.randomUUID()).clinicalNoteId(noteId).clinicId(clinicId)
                        .icd10Code("J45").kind(DiagnosisKind.PRIMARY).createdAt(LocalDateTime.now()).build()));

        var updated = controller.updateNote(patientId, noteId, request, servletRequest);
        var signedWithoutBody = controller.signNote(patientId, noteId, clinicId, null, servletRequest);
        var signed = controller.signNote(patientId, noteId, clinicId,
                new SignClinicalNoteRequest(List.of(new DiagnosisEntryRequest("J45", null))), servletRequest);
        var diagnoses = controller.getDiagnoses(patientId, noteId, clinicId);

        assertEquals(HttpStatus.OK, updated.getStatusCode());
        assertEquals(HttpStatus.OK, signedWithoutBody.getStatusCode());
        assertEquals(HttpStatus.OK, signed.getStatusCode());
        assertEquals("J45", diagnoses.getBody().getFirst().icd10Code());
        ArgumentCaptor<ManageClinicalNoteUseCase.SignNoteCommand> command = ArgumentCaptor.forClass(ManageClinicalNoteUseCase.SignNoteCommand.class);
        verify(noteUseCase, org.mockito.Mockito.times(2)).signClinicalNote(org.mockito.ArgumentMatchers.eq(noteId),
                org.mockito.ArgumentMatchers.eq(patientId), org.mockito.ArgumentMatchers.eq(clinicId),
                org.mockito.ArgumentMatchers.eq(userId), command.capture());
        assertEquals(List.of(), command.getAllValues().get(0).diagnoses());
        assertEquals(new ManageClinicalNoteUseCase.DiagnosisEntry("J45", null), command.getAllValues().get(1).diagnoses().getFirst());
        assertEquals("Dra. Ana", command.getAllValues().get(0).signerName());
    }

    @Test
    void createsAndListsAddendaWithAuditMetadata() {
        UUID addendumId = UUID.randomUUID();
        CreateClinicalNoteAddendumRequest request = new CreateClinicalNoteAddendumRequest(clinicId, "Corrección");
        ClinicalNoteAddendum addendum = ClinicalNoteAddendum.builder().id(addendumId).clinicalNoteId(noteId)
                .patientId(patientId).clinicId(clinicId).content("Corrección").createdByUserId(userId)
                .createdByUserName("Dra. Ana").ipAddress("192.0.2.10").userAgent("JUnit")
                .createdAt(LocalDateTime.now()).build();
        when(noteUseCase.addAddendum(any(), any(), any(), any(), any())).thenReturn(addendum);
        when(noteUseCase.getAddenda(noteId, patientId, clinicId, userId)).thenReturn(List.of(addendum));

        var created = controller.addAddendum(patientId, noteId, request, servletRequest);
        var listed = controller.getAddenda(patientId, noteId, clinicId, servletRequest);

        assertEquals(HttpStatus.CREATED, created.getStatusCode());
        assertEquals(addendumId, created.getBody().id());
        assertEquals(1, listed.getBody().size());
        assertEquals("Corrección", listed.getBody().getFirst().content());
        verify(noteUseCase).addAddendum(noteId, patientId, clinicId, userId,
                new ManageClinicalNoteUseCase.AddendumCommand("Corrección", "Dra. Ana", "192.0.2.10", "JUnit"));
    }

    private ClinicalNote note(NoteStatus status, UUID doctorId) {
        return ClinicalNote.builder().id(noteId).patientId(patientId).clinicId(clinicId).doctorId(doctorId)
                .subjective("S").objective("O").assessment("A").plan("P").status(status)
                .signedAt(status == NoteStatus.SIGNED ? LocalDateTime.now() : null)
                .signedByUserId(status == NoteStatus.SIGNED ? userId : null)
                .documentHash(status == NoteStatus.SIGNED ? "hash" : null).createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now()).build();
    }
}
