package com.jclinical.app.attachments;

import com.jclinical.attachments.AttachmentEntity;
import com.jclinical.attachments.AttachmentService;
import com.jclinical.attachments.SpringDataAttachmentRepository;
import com.jclinical.attachments.web.AttachmentController;
import com.jclinical.core.plan.ClinicPlanCode;
import com.jclinical.core.plan.ClinicPlanEntitlementPort;
import com.jclinical.core.plan.PlanSnapshot;
import com.jclinical.core.plan.PlanStatus;
import com.jclinical.core.security.PatientAccessAuthorizationPort;
import com.jclinical.core.security.PatientAccessAuthorizationPort.AccessDecision;
import com.jclinical.core.security.PatientAccessAuthorizationPort.AccessLevel;
import com.jclinical.users.infra.adapters.in.web.GlobalExceptionHandler;
import com.jclinical.users.infra.security.CurrentUserResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AttachmentFilenameValidationTest {

    private static final byte[] PNG_HEADER =
            {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

    private final SpringDataAttachmentRepository repository = mock(SpringDataAttachmentRepository.class);
    private final ClinicPlanEntitlementPort planPort = mock(ClinicPlanEntitlementPort.class);
    private final AttachmentService attachmentService = new AttachmentService(repository, planPort);
    private final CurrentUserResolver currentUser = mock(CurrentUserResolver.class);
    private final PatientAccessAuthorizationPort authorization = mock(PatientAccessAuthorizationPort.class);
    private final UUID patientId = UUID.randomUUID();
    private final UUID clinicId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private MockMvc mvc;

    @BeforeEach
    void setUp(@TempDir Path uploadDirectory) {
        ReflectionTestUtils.setField(attachmentService, "uploadDirectory", uploadDirectory.toString());
        when(repository.save(any(AttachmentEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(planPort.findPlanOrEmpty(clinicId)).thenReturn(Optional.of(
                new PlanSnapshot(ClinicPlanCode.MAX, PlanStatus.ACTIVE, 0, 0)));
        when(currentUser.getCurrentUserId()).thenReturn(userId);
        when(authorization.resolveAccess(userId, clinicId, patientId))
                .thenReturn(new AccessDecision(AccessLevel.READ_WRITE, false));

        mvc = MockMvcBuilders.standaloneSetup(
                        new AttachmentController(attachmentService, currentUser, authorization))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void filenameLongerThan255CharactersReturns400AndDoesNotSaveAttachment() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "a".repeat(256), "image/png", PNG_HEADER);

        mvc.perform(multipart("/api/v1/patients/{patientId}/attachments", patientId)
                        .file(file)
                        .param("clinicId", clinicId.toString())
                        .param("elementId", "consultation"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message")
                        .value("El nombre del archivo no puede exceder 255 caracteres."));

        verify(repository, never()).save(any(AttachmentEntity.class));
    }
}
