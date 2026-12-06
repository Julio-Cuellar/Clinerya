package com.jclinical.collaboration.infra;

import com.jclinical.collaboration.domain.model.AccessLevel;
import com.jclinical.collaboration.domain.model.ExternalAccessGrant;
import com.jclinical.collaboration.domain.model.ExternalAccessStatus;
import com.jclinical.collaboration.domain.ports.in.ManageExternalAccessUseCase;
import com.jclinical.collaboration.domain.ports.out.PatientDirectoryPort;
import com.jclinical.collaboration.infra.adapters.in.web.ExternalAccessController;
import com.jclinical.collaboration.infra.adapters.in.web.dto.InviteExternalAccessRequest;
import com.jclinical.users.infra.security.CurrentUserResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ExternalAccessControllerTest {

    @Mock ManageExternalAccessUseCase externalAccess;
    @Mock PatientDirectoryPort patients;
    @Mock CurrentUserResolver currentUser;
    @InjectMocks com.jclinical.collaboration.infra.adapters.in.web.ExternalAccessController controller;

    private final UUID clinicId = UUID.randomUUID();
    private final UUID patientId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final UUID grantId = UUID.randomUUID();
    private ExternalAccessGrant grant;

    @BeforeEach
    void setUp() {
        grant = ExternalAccessGrant.builder().id(grantId).sourceClinicId(clinicId).patientId(patientId)
                .invitedEmail("doctor@example.com").accessLevel(AccessLevel.READ_ONLY)
                .status(ExternalAccessStatus.PENDING).build();
        when(patients.findPatient(patientId, clinicId))
                .thenReturn(Optional.of(new PatientDirectoryPort.PatientSummary(patientId, clinicId, "Dra. Ada")));
    }

    @Test
    void invitesGrantUsingCurrentUserAndIncludesPatientName() {
        when(currentUser.getCurrentUserId()).thenReturn(userId);
        when(externalAccess.inviteExternalSpecialist(any())).thenReturn(grant);

        var response = controller.invite(clinicId, patientId, new InviteExternalAccessRequest("doctor@example.com", "READ_ONLY"));

        assertEquals(201, response.getStatusCode().value());
        assertEquals("Dra. Ada", response.getBody().patientName());
        assertEquals("PENDING", response.getBody().status());
        var command = ArgumentCaptor.forClass(ManageExternalAccessUseCase.InviteCommand.class);
        verify(externalAccess).inviteExternalSpecialist(command.capture());
        assertEquals(userId, command.getValue().invitingUserId());
        assertEquals(AccessLevel.READ_ONLY, command.getValue().accessLevel());
    }

    @Test
    void listsClinicAndUserGrantsAndMapsMissingPatientName() {
        when(currentUser.getCurrentUserId()).thenReturn(userId);
        when(currentUser.getCurrentUserEmail()).thenReturn("doctor@example.com");
        when(externalAccess.listGrantsBySourceClinic(clinicId)).thenReturn(List.of(grant));
        when(externalAccess.listGrantsForUser(userId, "doctor@example.com")).thenReturn(List.of(grant));
        when(patients.findPatient(patientId, clinicId)).thenReturn(Optional.empty());

        assertNull(controller.listByClinic(clinicId).getBody().getFirst().patientName());
        assertNull(controller.listMine().getBody().getFirst().patientName());
        verify(externalAccess).listGrantsForUser(userId, "doctor@example.com");
    }

    @Test
    void acceptsRejectsAndRevokesGrant() {
        when(currentUser.getCurrentUserId()).thenReturn(userId);
        when(currentUser.getCurrentUserEmail()).thenReturn("doctor@example.com");
        when(externalAccess.acceptInvitation(grantId, userId, "doctor@example.com")).thenReturn(grant);
        when(externalAccess.rejectInvitation(grantId, userId, "doctor@example.com")).thenReturn(grant);

        assertEquals(grantId, controller.accept(grantId).getBody().id());
        assertEquals(grantId, controller.reject(grantId).getBody().id());
        assertEquals(204, controller.revoke(clinicId, grantId).getStatusCode().value());
        verify(externalAccess).revokeAccess(grantId, clinicId);
    }
}
