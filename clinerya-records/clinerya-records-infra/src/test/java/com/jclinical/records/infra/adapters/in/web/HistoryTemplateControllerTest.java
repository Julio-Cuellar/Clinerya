package com.jclinical.records.infra.adapters.in.web;

import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.core.security.ClinicMembershipPort;
import com.jclinical.core.security.PatientAccessAuthorizationPort;
import com.jclinical.records.domain.model.MedicalHistoryTemplate;
import com.jclinical.records.domain.ports.in.ManageHistoryTemplateUseCase;
import com.jclinical.records.infra.adapters.in.web.dto.CreateHistoryTemplateRequest;
import com.jclinical.records.infra.adapters.in.web.dto.UpdateHistoryTemplateRequest;
import com.jclinical.users.infra.security.CurrentUserResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class HistoryTemplateControllerTest {
    private final UUID userId = UUID.randomUUID();
    private final UUID clinicId = UUID.randomUUID();
    private final UUID templateId = UUID.randomUUID();
    private final UUID patientId = UUID.randomUUID();

    @Mock ManageHistoryTemplateUseCase templates;
    @Mock CurrentUserResolver users;
    @Mock ClinicMembershipPort membership;
    @Mock PatientAccessAuthorizationPort access;
    private HistoryTemplateController controller;

    @BeforeEach
    void setUp() {
        when(users.getCurrentUserId()).thenReturn(userId);
        controller = new HistoryTemplateController(templates, users, membership, access);
    }

    @Test
    void staffCanCreateListReadUpdateAndDeleteTemplates() {
        MedicalHistoryTemplate template = MedicalHistoryTemplate.builder().id(templateId).clinicId(clinicId)
                .name("Primera consulta").description("Historia inicial").schemaJson("{}").active(true).build();
        when(membership.isActiveStaffMember(userId, clinicId)).thenReturn(true);
        when(templates.createTemplate(any(), any())).thenReturn(template);
        when(templates.getTemplatesByClinic(clinicId)).thenReturn(List.of(template));
        when(templates.getTemplate(templateId, clinicId)).thenReturn(Optional.of(template));
        when(templates.updateTemplate(any(), any(), any())).thenReturn(template);

        var created = controller.createTemplate(clinicId, new CreateHistoryTemplateRequest(
                "Primera consulta", "Historia inicial", "{}"));
        var listed = controller.getTemplates(clinicId, null);
        var found = controller.getTemplate(clinicId, templateId, null);
        var updated = controller.updateTemplate(clinicId, templateId, new UpdateHistoryTemplateRequest(
                "Actualizada", "Descripción", "{\"x\":1}", false));
        var deleted = controller.deleteTemplate(clinicId, templateId);

        assertEquals(201, created.getStatusCode().value());
        assertEquals("Primera consulta", created.getBody().name());
        assertEquals(1, listed.getBody().size());
        assertEquals(templateId, found.getBody().id());
        assertEquals(200, updated.getStatusCode().value());
        assertEquals(204, deleted.getStatusCode().value());
        verify(templates).deleteTemplate(templateId, clinicId);
    }

    @Test
    void externalPatientGrantAllowsReadingButNotStaffMutations() {
        MedicalHistoryTemplate template = MedicalHistoryTemplate.builder().id(templateId).clinicId(clinicId)
                .name("Historia").active(true).build();
        when(membership.isActiveStaffMember(userId, clinicId)).thenReturn(false);
        when(access.resolveAccess(userId, clinicId, patientId)).thenReturn(
                new PatientAccessAuthorizationPort.AccessDecision(PatientAccessAuthorizationPort.AccessLevel.READ_ONLY, true));
        when(templates.getTemplatesByClinic(clinicId)).thenReturn(List.of(template));
        when(templates.getTemplate(templateId, clinicId)).thenReturn(Optional.of(template));

        assertEquals(1, controller.getTemplates(clinicId, patientId).getBody().size());
        assertEquals(templateId, controller.getTemplate(clinicId, templateId, patientId).getBody().id());
        assertThrows(ClinicAccessDeniedException.class, () -> controller.createTemplate(clinicId,
                new CreateHistoryTemplateRequest("x", null, "{}")));
    }

    @Test
    void rejectsReadsWithoutMembershipOrPatientSpecificGrantAndReturnsNotFound() {
        when(membership.isActiveStaffMember(userId, clinicId)).thenReturn(false);
        when(access.resolveAccess(userId, clinicId, patientId)).thenReturn(
                new PatientAccessAuthorizationPort.AccessDecision(PatientAccessAuthorizationPort.AccessLevel.NONE, false));
        assertThrows(ClinicAccessDeniedException.class, () -> controller.getTemplates(clinicId, null));
        assertThrows(ClinicAccessDeniedException.class, () -> controller.getTemplates(clinicId, patientId));

        when(membership.isActiveStaffMember(userId, clinicId)).thenReturn(true);
        when(templates.getTemplate(templateId, clinicId)).thenReturn(Optional.empty());
        assertEquals(404, controller.getTemplate(clinicId, templateId, null).getStatusCode().value());
    }
}
