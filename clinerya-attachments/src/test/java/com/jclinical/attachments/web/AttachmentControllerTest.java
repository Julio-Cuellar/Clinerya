package com.jclinical.attachments.web;

import com.jclinical.attachments.AttachmentEntity;
import com.jclinical.attachments.AttachmentService;
import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.core.security.PatientAccessAuthorizationPort;
import com.jclinical.core.security.PatientAccessAuthorizationPort.AccessDecision;
import com.jclinical.core.security.PatientAccessAuthorizationPort.AccessLevel;
import com.jclinical.users.infra.security.CurrentUserResolver;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockMultipartFile;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AttachmentControllerTest {

    private final AttachmentService attachments = mock(AttachmentService.class);
    private final CurrentUserResolver currentUser = mock(CurrentUserResolver.class);
    private final PatientAccessAuthorizationPort authorization = mock(PatientAccessAuthorizationPort.class);
    private final AttachmentController controller = new AttachmentController(attachments, currentUser, authorization);
    private final UUID patientId = UUID.randomUUID();
    private final UUID clinicId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();

    @Test
    void uploadsAndListsAttachmentsWithWriteAndReadAccess() {
        grant(AccessLevel.READ_WRITE);
        AttachmentEntity saved = attachment("radiografía.png", "image/png");
        when(attachments.store(eq(clinicId), eq(patientId), eq("consultation"), any())).thenReturn(saved);
        when(attachments.listByPatientClinicAndElement(patientId, clinicId, "consultation")).thenReturn(List.of(saved));
        MockMultipartFile file = new MockMultipartFile("file", "radiografía.png", "image/png", new byte[]{1, 2});

        var uploaded = controller.upload(patientId, clinicId, "consultation", file);
        var listed = controller.list(patientId, clinicId, "consultation");

        assertEquals(201, uploaded.getStatusCode().value());
        assertEquals(saved.getId(), uploaded.getBody().id());
        assertEquals("radiografía.png", listed.getBody().getFirst().originalFilename());
        verify(attachments).store(clinicId, patientId, "consultation", file);
    }

    @Test
    void downloadsAsAttachmentAndSanitizesUserSuppliedFilename() {
        grant(AccessLevel.READ_WRITE);
        UUID attachmentId = UUID.randomUUID();
        AttachmentEntity attachment = attachment("../résumé\".pdf", "application/pdf");
        when(attachments.get(attachmentId, patientId)).thenReturn(attachment);
        when(attachments.readContent(attachment)).thenReturn(new byte[]{1, 2, 3});

        var response = controller.content(patientId, attachmentId);

        assertEquals("application/pdf", response.getHeaders().getContentType().toString());
        assertEquals("nosniff", response.getHeaders().getFirst("X-Content-Type-Options"));
        assertEquals("attachment; filename=\".._r_sum__.pdf\"; filename*=UTF-8''.._r%C3%A9sum%C3%A9_.pdf",
                response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION));
        assertEquals(3, response.getBody().length);
    }

    @Test
    void deletesOnlyWithWriteAccessAndRejectsInsufficientAccess() {
        UUID attachmentId = UUID.randomUUID();
        AttachmentEntity attachment = attachment("file.pdf", "application/pdf");
        when(attachments.get(attachmentId, patientId)).thenReturn(attachment);
        grant(AccessLevel.READ_ONLY);

        assertThrows(ClinicAccessDeniedException.class, () -> controller.upload(patientId, clinicId, "x",
                new MockMultipartFile("file", "x.pdf", "application/pdf", new byte[]{1})));
        assertThrows(ClinicAccessDeniedException.class, () -> controller.delete(patientId, attachmentId));
        verify(attachments, never()).delete(attachmentId, patientId);

        grant(AccessLevel.READ_WRITE);
        var response = controller.delete(patientId, attachmentId);
        assertEquals(204, response.getStatusCode().value());
        verify(attachments).delete(attachmentId, patientId);

        grant(AccessLevel.NONE);
        assertThrows(ClinicAccessDeniedException.class, () -> controller.list(patientId, clinicId, "x"));
    }

    @Test
    void usesSafeFallbackForBlankOriginalFilename() {
        grant(AccessLevel.READ_WRITE);
        UUID attachmentId = UUID.randomUUID();
        when(attachments.get(attachmentId, patientId)).thenReturn(attachment(null, "application/pdf"));
        when(attachments.readContent(any())).thenReturn(new byte[0]);

        var response = controller.content(patientId, attachmentId);

        assertEquals("attachment; filename=\"archivo\"; filename*=UTF-8''archivo",
                response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION));
    }

    private void grant(AccessLevel level) {
        when(currentUser.getCurrentUserId()).thenReturn(userId);
        when(authorization.resolveAccess(userId, clinicId, patientId)).thenReturn(new AccessDecision(level, false));
    }

    private AttachmentEntity attachment(String name, String contentType) {
        return AttachmentEntity.builder().id(UUID.randomUUID()).clinicId(clinicId).patientId(patientId)
                .originalFilename(name).contentType(contentType).sizeBytes(12).createdAt(LocalDateTime.now()).build();
    }
}
