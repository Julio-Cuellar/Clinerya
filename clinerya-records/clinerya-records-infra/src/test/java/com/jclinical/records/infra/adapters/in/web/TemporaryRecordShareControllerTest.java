package com.jclinical.records.infra.adapters.in.web;

import com.jclinical.records.domain.model.SharedSection;
import com.jclinical.records.domain.model.TemporaryRecordShare;
import com.jclinical.records.domain.ports.in.ManageTemporaryShareUseCase;
import com.jclinical.records.domain.ports.in.ManageTemporaryShareUseCase.ShareLinkView;
import com.jclinical.records.domain.ports.in.ManageTemporaryShareUseCase.SharedRecordSummary;
import com.jclinical.records.domain.ports.in.ManageTemporaryShareUseCase.SharedStudyContent;
import com.jclinical.users.infra.security.CurrentUserResolver;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TemporaryRecordShareControllerTest {

    @Mock ManageTemporaryShareUseCase shareUseCase;
    @Mock CurrentUserResolver currentUserResolver;
    @Mock HttpServletRequest servletRequest;

    private TemporaryRecordShareController controller;
    private UUID userId;
    private UUID clinicId;
    private UUID patientId;
    private UUID shareId;

    @BeforeEach
    void setUp() {
        controller = new TemporaryRecordShareController(shareUseCase, currentUserResolver);
        userId = UUID.randomUUID();
        clinicId = UUID.randomUUID();
        patientId = UUID.randomUUID();
        shareId = UUID.randomUUID();
    }

    @Test
    void createsAndManagesLinksWithDefaultAndParsedSectionRules() {
        when(currentUserResolver.getCurrentUserId()).thenReturn(userId);
        TemporaryRecordShare share = TemporaryRecordShare.builder().id(shareId).clinicId(clinicId).patientId(patientId)
                .email("reader@example.test").plaintextToken("secret").expiresAt(LocalDateTime.of(2026, 8, 1, 0, 0)).build();
        when(shareUseCase.createShareLink(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt(), any(), any())).thenReturn(share);
        when(shareUseCase.listActiveShares(clinicId, patientId, userId)).thenReturn(List.of(
                new ShareLinkView(shareId, "reader@example.test", userId, LocalDateTime.now(), share.getExpiresAt(), null, 0,
                        Set.of(SharedSection.STUDIES))));

        var defaultSections = controller.createShareLink(clinicId, patientId,
                new TemporaryRecordShareController.CreateShareRequest("reader@example.test", 0, List.of("bad", " ")));
        var selectedSections = controller.createShareLink(clinicId, patientId,
                new TemporaryRecordShareController.CreateShareRequest("reader@example.test", 14, List.of(" studies ", "clinical_notes")));
        var listed = controller.listShares(clinicId, patientId);
        var revoked = controller.revokeShare(clinicId, patientId, shareId);

        assertEquals(HttpStatus.CREATED, defaultSections.getStatusCode());
        assertEquals("secret", defaultSections.getBody().token());
        assertEquals(1, listed.getBody().size());
        assertEquals(HttpStatus.NO_CONTENT, revoked.getStatusCode());
        ArgumentCaptor<Integer> days = ArgumentCaptor.forClass(Integer.class);
        @SuppressWarnings("unchecked") ArgumentCaptor<Set<SharedSection>> sections = ArgumentCaptor.forClass(Set.class);
        verify(shareUseCase, org.mockito.Mockito.times(2)).createShareLink(org.mockito.ArgumentMatchers.eq(clinicId),
                org.mockito.ArgumentMatchers.eq(patientId), org.mockito.ArgumentMatchers.eq("reader@example.test"),
                days.capture(), sections.capture(), org.mockito.ArgumentMatchers.eq(userId));
        assertEquals(List.of(7, 14), days.getAllValues());
        assertEquals(SharedSection.all(), sections.getAllValues().get(0));
        assertEquals(Set.of(SharedSection.STUDIES, SharedSection.CLINICAL_NOTES), sections.getAllValues().get(1));
        verify(shareUseCase).revokeShare(clinicId, shareId, userId);
    }

    @Test
    void redeemsAndVerifiesPublicLinksAndReturnsSafeStudyDownloadHeaders() {
        when(servletRequest.getRemoteAddr()).thenReturn("192.0.2.12");
        when(servletRequest.getHeader("User-Agent")).thenReturn("JUnit");
        SharedRecordSummary summary = new SharedRecordSummary(patientId, "Ana", "CURP", "555", "a@example.test",
                "Clínica", Set.of(SharedSection.STUDIES), List.of(), List.of(), List.of(), List.of());
        byte[] content = new byte[] {1, 2, 3};
        when(shareUseCase.getSharedRecord("token", "192.0.2.12", "JUnit")).thenReturn(summary);
        when(shareUseCase.getSharedStudyContent("token", shareId, "192.0.2.12", "JUnit"))
                .thenReturn(new SharedStudyContent("scan\"/../résumé.pdf", "application/pdf", content));

        var redeemed = controller.getSharedRecord(new TemporaryRecordShareController.RedeemShareRequest("token"), servletRequest);
        var requested = controller.requestRecipientVerification(new TemporaryRecordShareController.RedeemShareRequest("token"));
        var confirmed = controller.confirmRecipientVerification(new TemporaryRecordShareController.ConfirmVerificationRequest("token", "123456"));
        var download = controller.getSharedStudyContent(shareId,
                new TemporaryRecordShareController.RedeemShareRequest("token"), servletRequest);

        assertEquals(HttpStatus.OK, redeemed.getStatusCode());
        assertEquals(patientId, redeemed.getBody().patientId());
        assertEquals(HttpStatus.NO_CONTENT, requested.getStatusCode());
        assertEquals(HttpStatus.NO_CONTENT, confirmed.getStatusCode());
        assertEquals(content.length, download.getBody().length);
        assertEquals("nosniff", download.getHeaders().getFirst("X-Content-Type-Options"));
        assertTrue(download.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION).startsWith("attachment;"));
        assertTrue(download.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION).contains("filename*=UTF-8''"));
        verify(shareUseCase).requestRecipientVerification("token");
        verify(shareUseCase).confirmRecipientVerification("token", "123456");
    }
}
