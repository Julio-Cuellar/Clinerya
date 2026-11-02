package com.jclinical.collaboration.domain.service;

import com.jclinical.collaboration.domain.model.AccessLevel;
import com.jclinical.collaboration.domain.model.ExternalAccessGrant;
import com.jclinical.collaboration.domain.model.ExternalAccessStatus;
import com.jclinical.collaboration.domain.ports.in.ManageExternalAccessUseCase.AccessCheckResult;
import com.jclinical.collaboration.domain.ports.in.ManageExternalAccessUseCase.InviteCommand;
import com.jclinical.collaboration.domain.ports.out.ClinicStaffDirectoryPort;
import com.jclinical.collaboration.domain.ports.out.ExternalAccessGrantRepositoryPort;
import com.jclinical.collaboration.domain.ports.out.PatientDirectoryPort;
import com.jclinical.collaboration.domain.ports.out.PatientDirectoryPort.PatientSummary;
import com.jclinical.collaboration.domain.ports.out.UserDirectoryPort;
import com.jclinical.collaboration.domain.ports.out.UserDirectoryPort.UserSummary;
import com.jclinical.core.security.ClinicAccessDeniedException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ExternalAccessServiceTest {

    @Mock private ExternalAccessGrantRepositoryPort repository;
    @Mock private ClinicStaffDirectoryPort staffDirectory;
    @Mock private UserDirectoryPort userDirectory;
    @Mock private PatientDirectoryPort patientDirectory;

    private ExternalAccessService service;

    private final UUID clinicId = UUID.randomUUID();
    private final UUID invitingUserId = UUID.randomUUID();
    private final UUID invitingStaffId = UUID.randomUUID();
    private final UUID patientId = UUID.randomUUID();
    private final UUID grantId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = new ExternalAccessService(repository, staffDirectory, userDirectory, patientDirectory);
    }

    private InviteCommand invite(String email) {
        return new InviteCommand(clinicId, invitingUserId, patientId, email, AccessLevel.READ_ONLY);
    }

    private void givenInviterAndPatient() {
        when(staffDirectory.findActiveStaffId(invitingUserId, clinicId)).thenReturn(Optional.of(invitingStaffId));
        when(patientDirectory.findPatient(patientId, clinicId))
                .thenReturn(Optional.of(new PatientSummary(patientId, clinicId, "Paciente")));
    }

    private ExternalAccessGrant grant(ExternalAccessStatus status, UUID externalUserId, String email) {
        return ExternalAccessGrant.builder().id(grantId).sourceClinicId(clinicId).patientId(patientId)
                .externalUserId(externalUserId).invitedEmail(email).accessLevel(AccessLevel.COMMENT)
                .status(status).build();
    }

    // ---------- inviteExternalSpecialist ----------

    @Test
    void inviteRejectsUsersWhoAreNotActiveStaffOfTheClinic() {
        when(staffDirectory.findActiveStaffId(invitingUserId, clinicId)).thenReturn(Optional.empty());

        assertThrows(ClinicAccessDeniedException.class, () -> service.inviteExternalSpecialist(invite("dr@ext.test")));

        verify(repository, never()).save(any());
    }

    @Test
    void inviteRejectsPatientOutsideClinic() {
        when(staffDirectory.findActiveStaffId(invitingUserId, clinicId)).thenReturn(Optional.of(invitingStaffId));
        when(patientDirectory.findPatient(patientId, clinicId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> service.inviteExternalSpecialist(invite("dr@ext.test")));

        verify(repository, never()).save(any());
    }

    @Test
    void inviteRejectsExistingUserWhoIsAlreadyClinicStaff() {
        givenInviterAndPatient();
        UUID invitedId = UUID.randomUUID();
        when(userDirectory.findByEmail("dr@ext.test"))
                .thenReturn(Optional.of(new UserSummary(invitedId, "dr@ext.test", "Dr Externo")));
        when(staffDirectory.findActiveStaffId(invitedId, clinicId)).thenReturn(Optional.of(UUID.randomUUID()));

        assertThrows(IllegalArgumentException.class, () -> service.inviteExternalSpecialist(invite("dr@ext.test")));

        verify(repository, never()).save(any());
    }

    @Test
    void inviteRejectsDuplicateForRegisteredSpecialist() {
        givenInviterAndPatient();
        UUID invitedId = UUID.randomUUID();
        when(userDirectory.findByEmail("dr@ext.test"))
                .thenReturn(Optional.of(new UserSummary(invitedId, "dr@ext.test", "Dr Externo")));
        when(staffDirectory.findActiveStaffId(invitedId, clinicId)).thenReturn(Optional.empty());
        when(repository.existsActiveOrPendingByClinicIdAndPatientIdAndExternalUserId(clinicId, patientId, invitedId))
                .thenReturn(true);

        assertThrows(IllegalArgumentException.class, () -> service.inviteExternalSpecialist(invite("dr@ext.test")));

        verify(repository, never()).save(any());
    }

    @Test
    void inviteRejectsDuplicateForUnregisteredEmail() {
        givenInviterAndPatient();
        when(userDirectory.findByEmail("nuevo@ext.test")).thenReturn(Optional.empty());
        when(repository.existsActiveOrPendingByClinicIdAndPatientIdAndEmail(clinicId, patientId, "nuevo@ext.test"))
                .thenReturn(true);

        assertThrows(IllegalArgumentException.class, () -> service.inviteExternalSpecialist(invite("nuevo@ext.test")));

        verify(repository, never()).save(any());
    }

    @Test
    void inviteBindsGrantToRegisteredSpecialist() {
        givenInviterAndPatient();
        UUID invitedId = UUID.randomUUID();
        when(userDirectory.findByEmail("dr@ext.test"))
                .thenReturn(Optional.of(new UserSummary(invitedId, "dr@ext.test", "Dr Externo")));
        when(staffDirectory.findActiveStaffId(invitedId, clinicId)).thenReturn(Optional.empty());
        when(repository.existsActiveOrPendingByClinicIdAndPatientIdAndExternalUserId(clinicId, patientId, invitedId))
                .thenReturn(false);
        when(repository.save(any(ExternalAccessGrant.class))).thenAnswer(inv -> inv.getArgument(0));

        ExternalAccessGrant grant = service.inviteExternalSpecialist(invite("dr@ext.test"));

        assertNotNull(grant.getId());
        assertEquals(invitedId, grant.getExternalUserId());
        assertEquals(invitingStaffId, grant.getInvitedByStaffId());
        assertEquals(clinicId, grant.getSourceClinicId());
        assertEquals(patientId, grant.getPatientId());
        assertEquals(AccessLevel.READ_ONLY, grant.getAccessLevel());
        assertEquals(ExternalAccessStatus.PENDING, grant.getStatus());
        assertNotNull(grant.getCreatedAt());
    }

    @Test
    void inviteLeavesExternalUserUnboundWhenEmailHasNoAccount() {
        givenInviterAndPatient();
        when(userDirectory.findByEmail("nuevo@ext.test")).thenReturn(Optional.empty());
        when(repository.existsActiveOrPendingByClinicIdAndPatientIdAndEmail(clinicId, patientId, "nuevo@ext.test"))
                .thenReturn(false);
        when(repository.save(any(ExternalAccessGrant.class))).thenAnswer(inv -> inv.getArgument(0));

        ExternalAccessGrant grant = service.inviteExternalSpecialist(invite("nuevo@ext.test"));

        assertNull(grant.getExternalUserId());
        assertEquals("nuevo@ext.test", grant.getInvitedEmail());
        assertEquals(ExternalAccessStatus.PENDING, grant.getStatus());
    }

    // ---------- aceptar / rechazar ----------

    @Test
    void acceptFailsWhenInvitationDoesNotExist() {
        when(repository.findById(grantId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class,
                () -> service.acceptInvitation(grantId, UUID.randomUUID(), "dr@ext.test"));
    }

    @Test
    void acceptRejectsAnotherUserWhenGrantIsAlreadyBound() {
        when(repository.findById(grantId))
                .thenReturn(Optional.of(grant(ExternalAccessStatus.PENDING, UUID.randomUUID(), "dr@ext.test")));

        assertThrows(ClinicAccessDeniedException.class,
                () -> service.acceptInvitation(grantId, UUID.randomUUID(), "dr@ext.test"));

        verify(repository, never()).save(any());
    }

    @Test
    void acceptActivatesGrantForTheBoundUser() {
        UUID userId = UUID.randomUUID();
        ExternalAccessGrant pending = grant(ExternalAccessStatus.PENDING, userId, "dr@ext.test");
        when(repository.findById(grantId)).thenReturn(Optional.of(pending));
        when(repository.save(pending)).thenReturn(pending);

        ExternalAccessGrant accepted = service.acceptInvitation(grantId, userId, "dr@ext.test");

        assertEquals(ExternalAccessStatus.ACCEPTED, accepted.getStatus());
        assertTrue(accepted.isActive());
        assertNotNull(accepted.getRespondedAt());
    }

    @Test
    void acceptBindsUnboundGrantWhenEmailMatchesIgnoringCase() {
        UUID userId = UUID.randomUUID();
        ExternalAccessGrant pending = grant(ExternalAccessStatus.PENDING, null, "Dr@Ext.test");
        when(repository.findById(grantId)).thenReturn(Optional.of(pending));
        when(repository.save(pending)).thenReturn(pending);

        ExternalAccessGrant accepted = service.acceptInvitation(grantId, userId, "dr@ext.TEST");

        assertEquals(userId, accepted.getExternalUserId());
        assertEquals(ExternalAccessStatus.ACCEPTED, accepted.getStatus());
    }

    @Test
    void acceptRejectsUnboundGrantWhenEmailDoesNotMatch() {
        ExternalAccessGrant pending = grant(ExternalAccessStatus.PENDING, null, "dr@ext.test");
        when(repository.findById(grantId)).thenReturn(Optional.of(pending));

        assertThrows(ClinicAccessDeniedException.class,
                () -> service.acceptInvitation(grantId, UUID.randomUUID(), "otro@ext.test"));

        assertNull(pending.getExternalUserId());
        verify(repository, never()).save(any());
    }

    @Test
    void acceptFailsWhenInvitationWasAlreadyAnswered() {
        UUID userId = UUID.randomUUID();
        when(repository.findById(grantId))
                .thenReturn(Optional.of(grant(ExternalAccessStatus.REJECTED, userId, "dr@ext.test")));

        assertThrows(IllegalStateException.class, () -> service.acceptInvitation(grantId, userId, "dr@ext.test"));

        verify(repository, never()).save(any());
    }

    @Test
    void rejectMarksPendingGrantAsRejected() {
        UUID userId = UUID.randomUUID();
        ExternalAccessGrant pending = grant(ExternalAccessStatus.PENDING, userId, "dr@ext.test");
        when(repository.findById(grantId)).thenReturn(Optional.of(pending));
        when(repository.save(pending)).thenReturn(pending);

        ExternalAccessGrant rejected = service.rejectInvitation(grantId, userId, "dr@ext.test");

        assertEquals(ExternalAccessStatus.REJECTED, rejected.getStatus());
        assertFalse(rejected.isActive());
        assertNotNull(rejected.getRespondedAt());
    }

    @Test
    void rejectDeniesUserWhoDoesNotOwnTheInvitation() {
        when(repository.findById(grantId))
                .thenReturn(Optional.of(grant(ExternalAccessStatus.PENDING, UUID.randomUUID(), "dr@ext.test")));

        assertThrows(ClinicAccessDeniedException.class,
                () -> service.rejectInvitation(grantId, UUID.randomUUID(), "dr@ext.test"));
    }

    // ---------- revocar ----------

    @Test
    void revokeFailsWhenGrantDoesNotExist() {
        when(repository.findById(grantId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> service.revokeAccess(grantId, clinicId));
    }

    @Test
    void revokeDeniesClinicThatDoesNotOwnTheGrant() {
        ExternalAccessGrant accepted = grant(ExternalAccessStatus.ACCEPTED, UUID.randomUUID(), "dr@ext.test");
        when(repository.findById(grantId)).thenReturn(Optional.of(accepted));

        assertThrows(ClinicAccessDeniedException.class, () -> service.revokeAccess(grantId, UUID.randomUUID()));

        assertEquals(ExternalAccessStatus.ACCEPTED, accepted.getStatus());
        verify(repository, never()).save(any());
    }

    @Test
    void revokeEndsActiveAccess() {
        ExternalAccessGrant accepted = grant(ExternalAccessStatus.ACCEPTED, UUID.randomUUID(), "dr@ext.test");
        when(repository.findById(grantId)).thenReturn(Optional.of(accepted));

        service.revokeAccess(grantId, clinicId);

        assertEquals(ExternalAccessStatus.REVOKED, accepted.getStatus());
        assertNotNull(accepted.getRevokedAt());
        verify(repository).save(accepted);
    }

    @Test
    void revokeFailsForAlreadyRejectedGrants() {
        ExternalAccessGrant rejected = grant(ExternalAccessStatus.REJECTED, UUID.randomUUID(), "dr@ext.test");
        when(repository.findById(grantId)).thenReturn(Optional.of(rejected));

        assertThrows(IllegalStateException.class, () -> service.revokeAccess(grantId, clinicId));

        verify(repository, never()).save(any());
    }

    // ---------- consultas ----------

    @Test
    void listBySourceClinicDelegatesToRepository() {
        List<ExternalAccessGrant> grants = List.of(grant(ExternalAccessStatus.PENDING, null, "a@ext.test"));
        when(repository.findBySourceClinicId(clinicId)).thenReturn(grants);

        assertEquals(grants, service.listGrantsBySourceClinic(clinicId));
    }

    @Test
    void listForUserMergesBoundGrantsWithPendingInvitationsByEmail() {
        UUID userId = UUID.randomUUID();
        ExternalAccessGrant bound = grant(ExternalAccessStatus.ACCEPTED, userId, "dr@ext.test");
        ExternalAccessGrant byEmail = grant(ExternalAccessStatus.PENDING, null, "dr@ext.test");
        when(repository.findByExternalUserId(userId)).thenReturn(List.of(bound));
        when(repository.findPendingByInvitedEmailIgnoreCaseAndExternalUserIdIsNull("dr@ext.test"))
                .thenReturn(List.of(byEmail));

        List<ExternalAccessGrant> result = service.listGrantsForUser(userId, "dr@ext.test");

        assertEquals(List.of(bound, byEmail), result);
    }

    @Test
    void checkAccessGrantsOnlyWhenAnActiveGrantExists() {
        UUID userId = UUID.randomUUID();
        when(repository.findActiveByExternalUserIdAndClinicIdAndPatientId(userId, clinicId, patientId))
                .thenReturn(Optional.of(grant(ExternalAccessStatus.ACCEPTED, userId, "dr@ext.test")));

        AccessCheckResult result = service.checkAccess(userId, clinicId, patientId);

        assertTrue(result.granted());
        assertEquals(AccessLevel.COMMENT, result.accessLevel());
    }

    @Test
    void checkAccessReturnsNoneWhenThereIsNoActiveGrant() {
        UUID userId = UUID.randomUUID();
        when(repository.findActiveByExternalUserIdAndClinicIdAndPatientId(userId, clinicId, patientId))
                .thenReturn(Optional.empty());

        AccessCheckResult result = service.checkAccess(userId, clinicId, patientId);

        assertFalse(result.granted());
        assertNull(result.accessLevel());
    }

    @Test
    void grantMatchesEmailIgnoringCaseAndHandlesMissingEmail() {
        assertTrue(ExternalAccessGrant.builder().invitedEmail("Dr@Ext.test").build().matchesEmail("dr@ext.TEST"));
        assertFalse(ExternalAccessGrant.builder().invitedEmail("dr@ext.test").build().matchesEmail("otro@ext.test"));
        assertFalse(ExternalAccessGrant.builder().build().matchesEmail("dr@ext.test"));
    }
}
