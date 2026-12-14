package com.jclinical.users.infra.adapters.in.web;

import com.jclinical.clinics.domain.model.Clinic;
import com.jclinical.clinics.domain.ports.in.ManageClinicUseCase;
import com.jclinical.core.security.StaffPermission;
import com.jclinical.staff.domain.model.StaffPermissionOverrideState;
import com.jclinical.staff.domain.model.StaffRole;
import com.jclinical.staff.domain.ports.in.ManageClinicStaffUseCase;
import com.jclinical.users.domain.model.User;
import com.jclinical.users.domain.ports.out.UserRepositoryPort;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuthMeControllerTest {
    private UserRepositoryPort users;
    private ManageClinicUseCase clinics;
    private ManageClinicStaffUseCase clinicStaff;
    private AuthMeController controller;

    @BeforeEach
    void setUp() {
        users = mock(UserRepositoryPort.class);
        clinics = mock(ManageClinicUseCase.class);
        clinicStaff = mock(ManageClinicStaffUseCase.class);
        controller = new AuthMeController(users, clinics, clinicStaff);
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void returnsPlatformAdminTrueForPlatformAdministrator() {
        User user = user(true);
        authenticate(user.getEmail());
        when(users.findByEmail(user.getEmail())).thenReturn(Optional.of(user));
        when(clinics.getClinicsByOwner(user.getId())).thenReturn(List.of());

        var response = controller.getMe().getBody();

        assertTrue(response.platformAdmin());
    }

    @Test
    void returnsPlatformAdminFalseAndPreservesClinicAccessDetailsForRegularUser() {
        User user = user(false);
        UUID clinicId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();
        Clinic clinic = Clinic.builder().id(clinicId).name("Clínica de prueba").build();
        authenticate(user.getEmail());
        when(users.findByEmail(user.getEmail())).thenReturn(Optional.of(user));
        when(clinics.getClinicsByOwner(user.getId())).thenReturn(List.of(clinic));
        when(clinicStaff.getActiveStaffByUserAndClinic(user.getId(), clinicId)).thenReturn(Optional.of(
                new ManageClinicStaffUseCase.StaffSummary(staffId, clinicId, user.getId(), StaffRole.DOCTOR,
                        "Usuario de prueba", true, true)));
        when(clinicStaff.getPermissions(clinicId, staffId)).thenReturn(new ManageClinicStaffUseCase.PermissionSummary(
                staffId, StaffRole.DOCTOR, List.of(new ManageClinicStaffUseCase.PermissionItem(
                        StaffPermission.VIEW_PATIENTS, StaffPermissionOverrideState.INHERIT, true))));

        var response = controller.getMe().getBody();

        assertFalse(response.platformAdmin());
        assertEquals(1, response.clinics().size());
        var clinicResponse = response.clinics().get(0);
        assertEquals(clinicId, clinicResponse.id());
        assertEquals("Clínica de prueba", clinicResponse.name());
        assertEquals("DOCTOR", clinicResponse.role());
        assertEquals(List.of("VIEW_PATIENTS"), clinicResponse.permissions());
        assertTrue(clinicResponse.attendsPatients());
    }

    @Test
    void rejectsRequestWhenThereIsNoAuthentication() {
        SecurityContextHolder.clearContext();

        IllegalStateException exception = assertThrows(IllegalStateException.class, controller::getMe);

        assertEquals("Usuario no autenticado", exception.getMessage());
    }

    private User user(boolean platformAdmin) {
        return User.builder()
                .id(UUID.randomUUID())
                .email("usuario@example.test")
                .fullName("Usuario de prueba")
                .active(true)
                .platformAdmin(platformAdmin)
                .build();
    }

    private void authenticate(String email) {
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(email, "token", List.of()));
    }
}
