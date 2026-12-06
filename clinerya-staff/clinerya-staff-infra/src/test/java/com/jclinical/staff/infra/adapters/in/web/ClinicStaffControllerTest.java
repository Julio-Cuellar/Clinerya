package com.jclinical.staff.infra.adapters.in.web;

import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.core.security.StaffPermission;
import com.jclinical.core.security.StaffPermissionCheckerPort;
import com.jclinical.staff.domain.model.StaffPermissionOverrideState;
import com.jclinical.staff.domain.model.StaffRole;
import com.jclinical.staff.domain.ports.in.ManageClinicStaffUseCase;
import com.jclinical.users.infra.security.CurrentUserResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ClinicStaffControllerTest {

    @Mock ManageClinicStaffUseCase staffUseCase;
    @Mock CurrentUserResolver currentUserResolver;
    @Mock StaffPermissionCheckerPort permissionChecker;

    private ClinicStaffController controller;
    private UUID clinicId;
    private UUID staffId;
    private UUID userId;

    @BeforeEach
    void setUp() {
        controller = new ClinicStaffController(staffUseCase, currentUserResolver, permissionChecker);
        clinicId = UUID.randomUUID();
        staffId = UUID.randomUUID();
        userId = UUID.randomUUID();
        when(currentUserResolver.getCurrentUserId()).thenReturn(userId);
    }

    @Test
    void listsStaffWithOptionalRoleAndRejectsUnknownRoleOrDeniedAccess() {
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.VIEW_STAFF)).thenReturn(true);
        ManageClinicStaffUseCase.StaffSummary staff = new ManageClinicStaffUseCase.StaffSummary(
                staffId, clinicId, userId, StaffRole.DOCTOR, "Dra. Ana");
        when(staffUseCase.listStaffByClinic(clinicId, null)).thenReturn(List.of(staff));
        when(staffUseCase.listStaffByClinic(clinicId, StaffRole.DOCTOR)).thenReturn(List.of(staff));
        assertEquals(1, controller.getStaff(clinicId, null).getBody().size());
        assertEquals(1, controller.getStaff(clinicId, " doctor ").getBody().size());
        assertEquals(1, controller.getStaff(clinicId, " ").getBody().size());
        assertThrows(IllegalArgumentException.class, () -> controller.getStaff(clinicId, "not-a-role"));
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.VIEW_STAFF)).thenReturn(false);
        assertThrows(ClinicAccessDeniedException.class, () -> controller.getStaff(clinicId, null));
    }

    @Test
    void addsInvitesAndUpdatesStaffAndValidatesRoleInputs() {
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.MANAGE_STAFF)).thenReturn(true);
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.VIEW_STAFF)).thenReturn(true);
        ManageClinicStaffUseCase.StaffSummary staff = new ManageClinicStaffUseCase.StaffSummary(
                staffId, clinicId, userId, StaffRole.ASSISTANT, "Sam");
        ManageClinicStaffUseCase.StaffInvitationSummary invitation = new ManageClinicStaffUseCase.StaffInvitationSummary(
                UUID.randomUUID(), clinicId, "sam@example.test", StaffRole.ASSISTANT, "token", false, null);
        when(staffUseCase.addStaff(clinicId, "sam@example.test", StaffRole.ASSISTANT)).thenReturn(staff);
        when(staffUseCase.inviteStaff(clinicId, "sam@example.test", StaffRole.ASSISTANT)).thenReturn(invitation);
        when(staffUseCase.updateStaff(clinicId, staffId, StaffRole.ASSISTANT)).thenReturn(staff);
        when(staffUseCase.listInvitations(clinicId)).thenReturn(List.of(invitation));

        assertEquals(HttpStatus.CREATED, controller.addStaff(clinicId,
                new ClinicStaffController.AddStaffRequest("sam@example.test", " assistant ")).getStatusCode());
        assertEquals(HttpStatus.CREATED, controller.inviteStaff(clinicId,
                new ClinicStaffController.AddStaffRequest("sam@example.test", "ASSISTANT")).getStatusCode());
        assertEquals(StaffRole.ASSISTANT, controller.updateStaff(clinicId, staffId,
                new ClinicStaffController.UpdateStaffRequest("assistant")).getBody().role());
        assertThrows(IllegalArgumentException.class, () -> controller.addStaff(clinicId,
                new ClinicStaffController.AddStaffRequest("x", " ")));
        assertThrows(IllegalArgumentException.class, () -> controller.inviteStaff(clinicId,
                new ClinicStaffController.AddStaffRequest("x", "bad")));
        assertThrows(IllegalArgumentException.class, () -> controller.updateStaff(clinicId, staffId,
                new ClinicStaffController.UpdateStaffRequest("bad")));
        assertEquals(1, controller.getInvitations(clinicId).getBody().size());
        verify(staffUseCase).listInvitations(clinicId);
    }

    @Test
    void readsChangesAndRemovesStaffPermissions() {
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.VIEW_STAFF)).thenReturn(true);
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.MANAGE_STAFF)).thenReturn(true);
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.MANAGE_STAFF_PERMISSIONS)).thenReturn(true);
        ManageClinicStaffUseCase.PermissionSummary summary = new ManageClinicStaffUseCase.PermissionSummary(
                staffId, StaffRole.DOCTOR, List.of());
        when(staffUseCase.getPermissions(clinicId, staffId)).thenReturn(summary);
        when(staffUseCase.updatePermissions(org.mockito.ArgumentMatchers.eq(clinicId), org.mockito.ArgumentMatchers.eq(staffId), anyList()))
                .thenReturn(summary);

        assertEquals(summary, controller.getPermissions(clinicId, staffId).getBody());
        assertEquals(summary, controller.updatePermissions(clinicId, staffId,
                new ClinicStaffController.UpdatePermissionsRequest(List.of(
                        new ClinicStaffController.PermissionChangeRequest("manage_staff", "granted")))).getBody());
        assertEquals(summary, controller.updatePermissions(clinicId, staffId, null).getBody());
        verify(staffUseCase).updatePermissions(clinicId, staffId, List.of(new ManageClinicStaffUseCase.PermissionChange(
                StaffPermission.MANAGE_STAFF, StaffPermissionOverrideState.GRANTED)));
        verify(staffUseCase).updatePermissions(clinicId, staffId, List.of());
        assertThrows(IllegalArgumentException.class, () -> controller.updatePermissions(clinicId, staffId,
                new ClinicStaffController.UpdatePermissionsRequest(List.of(new ClinicStaffController.PermissionChangeRequest(null, "GRANTED")))));
        assertThrows(IllegalArgumentException.class, () -> controller.updatePermissions(clinicId, staffId,
                new ClinicStaffController.UpdatePermissionsRequest(List.of(new ClinicStaffController.PermissionChangeRequest("INVALID", "GRANTED")))));
        assertEquals(HttpStatus.NO_CONTENT, controller.removeStaff(clinicId, staffId).getStatusCode());
        verify(staffUseCase).removeStaff(clinicId, staffId);
    }
}
