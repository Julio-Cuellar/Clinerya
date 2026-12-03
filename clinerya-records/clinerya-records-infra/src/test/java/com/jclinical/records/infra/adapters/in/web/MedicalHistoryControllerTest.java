package com.jclinical.records.infra.adapters.in.web;

import com.jclinical.records.domain.model.MedicalHistory;
import com.jclinical.records.domain.model.MedicalHistoryVersion;
import com.jclinical.records.domain.ports.in.ManageMedicalHistoryUseCase;
import com.jclinical.records.domain.ports.in.ManageRecordAccessLogUseCase;
import com.jclinical.records.infra.adapters.in.web.dto.SaveMedicalHistoryRequest;
import com.jclinical.records.infra.signature.MedicalHistorySignatureAuditService;
import com.jclinical.users.domain.model.User;
import com.jclinical.users.infra.security.CurrentUserResolver;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MedicalHistoryControllerTest {

    @Mock ManageMedicalHistoryUseCase historyUseCase;
    @Mock CurrentUserResolver currentUserResolver;
    @Mock MedicalHistorySignatureAuditService signatureAuditService;
    @Mock ManageRecordAccessLogUseCase accessLogUseCase;
    @Mock HttpServletRequest servletRequest;

    private MedicalHistoryController controller;
    private UUID userId;
    private UUID clinicId;
    private UUID patientId;
    private UUID templateId;
    private User currentUser;

    @BeforeEach
    void setUp() {
        controller = new MedicalHistoryController(historyUseCase, currentUserResolver, signatureAuditService, accessLogUseCase);
        userId = UUID.randomUUID();
        clinicId = UUID.randomUUID();
        patientId = UUID.randomUUID();
        templateId = UUID.randomUUID();
        currentUser = User.builder().id(userId).fullName("  Dra. Ana  ").email("ana@example.test").build();
        when(currentUserResolver.getCurrentUser()).thenReturn(currentUser);
    }

    @Test
    void listsHistoriesAndWritesReadAccessLog() {
        stubRequestMetadata();
        LocalDateTime now = LocalDateTime.now();
        MedicalHistory history = history(UUID.randomUUID(), "{\"smoker\":false}", now);
        when(historyUseCase.getMedicalHistories(patientId, clinicId, userId)).thenReturn(List.of(history));

        var response = controller.getMedicalHistories(patientId, clinicId, servletRequest);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(history.getId(), response.getBody().getFirst().id());
        assertEquals(history.getAnswersJson(), response.getBody().getFirst().answersJson());
        verify(accessLogUseCase).logAccess(clinicId, patientId, userId, "Dra. Ana", "MEDICAL_HISTORY", null,
                "READ", "192.0.2.8", "JUnit");
    }

    @Test
    void findsHistoryByTemplateAndOnlyLogsWhenFound() {
        stubRequestMetadata();
        MedicalHistory history = history(UUID.randomUUID(), "{}", LocalDateTime.now());
        when(historyUseCase.getMedicalHistoryByTemplate(patientId, templateId, clinicId, userId))
                .thenReturn(Optional.of(history), Optional.empty());

        var found = controller.getMedicalHistoryByTemplate(patientId, templateId, clinicId, servletRequest);
        var missing = controller.getMedicalHistoryByTemplate(patientId, templateId, clinicId, servletRequest);

        assertEquals(HttpStatus.OK, found.getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, missing.getStatusCode());
        verify(accessLogUseCase).logAccess(clinicId, patientId, userId, "Dra. Ana", "MEDICAL_HISTORY",
                history.getId(), "READ", "192.0.2.8", "JUnit");
    }

    @Test
    void savesHistoryAndRecordsAuditUsingEmailWhenNameIsBlank() {
        stubRequestMetadata();
        currentUser.setFullName(" ");
        UUID historyId = UUID.randomUUID();
        SaveMedicalHistoryRequest request = new SaveMedicalHistoryRequest(clinicId, templateId, "{\"answer\":1}");
        MedicalHistory history = history(historyId, request.answersJson(), LocalDateTime.now());
        when(historyUseCase.getMedicalHistoryByTemplate(patientId, templateId, clinicId, userId)).thenReturn(Optional.empty());
        when(historyUseCase.saveMedicalHistory(org.mockito.ArgumentMatchers.eq(patientId), org.mockito.ArgumentMatchers.eq(clinicId),
                org.mockito.ArgumentMatchers.any(ManageMedicalHistoryUseCase.SaveHistoryCommand.class), org.mockito.ArgumentMatchers.eq(userId)))
                .thenReturn(history);

        var response = controller.saveMedicalHistory(patientId, request, servletRequest);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(historyId, response.getBody().id());
        verify(historyUseCase).saveMedicalHistory(patientId, clinicId,
                new ManageMedicalHistoryUseCase.SaveHistoryCommand(templateId, request.answersJson(), "ana@example.test",
                        "192.0.2.8", "JUnit"), userId);
        verify(accessLogUseCase).logAccess(clinicId, patientId, userId, "ana@example.test", "MEDICAL_HISTORY",
                historyId, "WRITE", "192.0.2.8", "JUnit");
        verify(signatureAuditService).recordSignatures(history, null, userId, "ana@example.test", "192.0.2.8", "JUnit");
    }

    @Test
    void mapsHistoryVersionsAndReturnsNotFoundForUnknownVersion() {
        LocalDateTime now = LocalDateTime.now();
        MedicalHistoryVersion version = MedicalHistoryVersion.builder().id(UUID.randomUUID())
                .medicalHistoryId(UUID.randomUUID()).version(2).answersJson("{\"v\":2}")
                .changedByUserId(userId).changedByUserName("Dra. Ana").ipAddress("192.0.2.8")
                .userAgent("JUnit").createdAt(now).build();
        when(historyUseCase.getMedicalHistoryVersions(patientId, templateId, clinicId, userId)).thenReturn(List.of(version));
        when(historyUseCase.getMedicalHistoryVersion(patientId, templateId, 2, clinicId, userId)).thenReturn(Optional.of(version));
        when(historyUseCase.getMedicalHistoryVersion(patientId, templateId, 9, clinicId, userId)).thenReturn(Optional.empty());

        var versions = controller.getHistoryVersions(patientId, templateId, clinicId);
        var found = controller.getHistoryVersion(patientId, templateId, 2, clinicId);
        var missing = controller.getHistoryVersion(patientId, templateId, 9, clinicId);

        assertEquals(2, versions.getBody().getFirst().version());
        assertEquals(version.getId(), found.getBody().id());
        assertEquals(HttpStatus.NOT_FOUND, missing.getStatusCode());
        assertTrue(versions.getBody().getFirst().createdAt().equals(now));
    }

    private MedicalHistory history(UUID id, String answers, LocalDateTime timestamp) {
        return MedicalHistory.builder().id(id).patientId(patientId).clinicId(clinicId).templateId(templateId)
                .answersJson(answers).version(1).createdAt(timestamp).updatedAt(timestamp).build();
    }

    private void stubRequestMetadata() {
        when(servletRequest.getRemoteAddr()).thenReturn("192.0.2.8");
        when(servletRequest.getHeader("User-Agent")).thenReturn("JUnit");
    }
}
