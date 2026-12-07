package com.jclinical.users.infra.adapters.in.web;

import com.jclinical.staff.domain.model.ClinicStaffInvitation;
import com.jclinical.staff.domain.model.StaffRole;
import com.jclinical.staff.domain.ports.in.ManageStaffOnboardingUseCase;
import com.jclinical.staff.domain.ports.out.ClinicStaffInvitationRepositoryPort;
import com.jclinical.staff.domain.ports.out.ClinicStaffRepositoryPort;
import com.jclinical.staff.domain.ports.out.DoctorProfileRepositoryPort;
import com.jclinical.users.domain.model.Theme;
import com.jclinical.users.domain.model.User;
import com.jclinical.users.domain.ports.in.RegisterUserUseCase;
import com.jclinical.users.domain.ports.in.ResendVerificationCodeUseCase;
import com.jclinical.users.domain.ports.in.VerifyUserEmailUseCase;
import com.jclinical.users.domain.ports.out.EmailSenderPort;
import com.jclinical.users.domain.ports.out.PasswordHasherPort;
import com.jclinical.users.domain.ports.out.UserRepositoryPort;
import com.jclinical.users.domain.service.PasswordResetService;
import com.jclinical.users.infra.adapters.in.web.dto.RegisterUserRequest;
import com.jclinical.users.infra.adapters.in.web.dto.ResendVerificationCodeRequest;
import com.jclinical.users.infra.adapters.in.web.dto.VerifyEmailRequest;
import com.jclinical.users.infra.adapters.out.UserMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserControllerTest {
    private RegisterUserUseCase register;
    private VerifyUserEmailUseCase verifyEmail;
    private ResendVerificationCodeUseCase resend;
    private UserMapper mapper;
    private UserRepositoryPort users;
    private ClinicStaffInvitationRepositoryPort invitations;
    private ClinicStaffRepositoryPort staff;
    private DoctorProfileRepositoryPort doctors;
    private PasswordHasherPort hasher;
    private PasswordResetService passwordReset;
    private ManageStaffOnboardingUseCase onboarding;
    private com.jclinical.staff.domain.ports.in.ManageClinicStaffUseCase clinicStaff;
    private UserController controller;

    @BeforeEach
    void setUp() {
        register = mock(RegisterUserUseCase.class);
        verifyEmail = mock(VerifyUserEmailUseCase.class);
        resend = mock(ResendVerificationCodeUseCase.class);
        mapper = mock(UserMapper.class);
        users = mock(UserRepositoryPort.class);
        invitations = mock(ClinicStaffInvitationRepositoryPort.class);
        staff = mock(ClinicStaffRepositoryPort.class);
        doctors = mock(DoctorProfileRepositoryPort.class);
        hasher = mock(PasswordHasherPort.class);
        passwordReset = mock(PasswordResetService.class);
        onboarding = mock(ManageStaffOnboardingUseCase.class);
        clinicStaff = mock(com.jclinical.staff.domain.ports.in.ManageClinicStaffUseCase.class);
        controller = new UserController(register, verifyEmail, resend, mapper, users, invitations, staff, doctors,
                hasher, passwordReset, onboarding, clinicStaff);
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void registrationVerificationResendAndPasswordRecoveryRoutesDelegate() {
        User user = User.builder().id(UUID.randomUUID()).email("ana@example.test").fullName("Ana").build();
        var response = new com.jclinical.users.infra.adapters.in.web.dto.UserResponse(
                user.getId(), user.getEmail(), user.getFullName(), null, null, false, "LIGHT", true);
        when(register.registerUser(any())).thenReturn(user);
        when(mapper.toResponse(user)).thenReturn(response);
        when(verifyEmail.verifyEmail("ana@example.test", "token-ok")).thenReturn(true, false);

        var registered = controller.register(new RegisterUserRequest("ana@example.test", "password123", "Ana", "Clínica"));
        var verified = controller.verifyEmail(new VerifyEmailRequest("ana@example.test", "token-ok"));
        var rejected = controller.verifyEmail(new VerifyEmailRequest("ana@example.test", "bad"));
        var resent = controller.resendVerification(new ResendVerificationCodeRequest("ana@example.test"));
        var resetRequested = controller.requestPasswordReset(new UserController.PasswordResetRequest("ana@example.test"));
        var reset = controller.confirmPasswordReset(new UserController.PasswordResetConfirmRequest("reset-token", "newPassword123"));

        assertEquals(201, registered.getStatusCode().value());
        assertEquals(user.getId(), registered.getBody().id());
        assertEquals(200, verified.getStatusCode().value());
        assertEquals(400, rejected.getStatusCode().value());
        assertEquals(200, resent.getStatusCode().value());
        assertEquals(200, resetRequested.getStatusCode().value());
        assertEquals(200, reset.getStatusCode().value());
        verify(register).registerUser(new RegisterUserUseCase.RegisterUserCommand(
                "ana@example.test", "password123", "Ana", "Clínica"));
        verify(resend).resendVerificationCode("ana@example.test");
        verify(passwordReset).requestReset("ana@example.test");
        verify(passwordReset).resetPassword("reset-token", "newPassword123");
    }

    @Test
    void staffRegistrationIsBlockedWhenThePlanHasNoSeatLeftAndCreatesNothing() {
        UUID clinicId = UUID.randomUUID();
        ClinicStaffInvitation invitation = ClinicStaffInvitation.builder().id(UUID.randomUUID()).clinicId(clinicId)
                .email("lleno@example.test").role(StaffRole.ASSISTANT).expiresAt(LocalDateTime.now().plusHours(1)).build();
        when(invitations.findByTokenAndUsedFalse("invite-token")).thenReturn(Optional.of(invitation));
        when(users.existsByEmail(invitation.getEmail())).thenReturn(false);
        org.mockito.Mockito.doThrow(new com.jclinical.core.plan.PlanLimitExceededException(
                com.jclinical.core.plan.PlanLimitType.USERS, 2, 2)).when(clinicStaff).requireSeatAvailable(clinicId);

        assertThrows(com.jclinical.core.plan.PlanLimitExceededException.class, () -> controller.registerStaff(
                new UserController.RegisterStaffInvitationRequest("invite-token", "Ana", "securePass123")));

        verify(users, org.mockito.Mockito.never()).save(any(User.class));
        verify(staff, org.mockito.Mockito.never()).save(any());
        assertEquals(false, invitation.isUsed());
    }

    @Test
    void staffRegistrationValidatesInvitationAndCreatesDoctorProfileOnlyForDoctors() {
        UUID clinicId = UUID.randomUUID();
        UUID invitationId = UUID.randomUUID();
        ClinicStaffInvitation invitation = ClinicStaffInvitation.builder().id(invitationId).clinicId(clinicId)
                .email("doctor@example.test").role(StaffRole.DOCTOR).expiresAt(LocalDateTime.now().plusHours(1)).build();
        when(invitations.findByTokenAndUsedFalse("invite-token")).thenReturn(Optional.of(invitation));
        when(users.existsByEmail(invitation.getEmail())).thenReturn(false);
        when(hasher.hash("securePass123")).thenReturn("hashed");

        var result = controller.registerStaff(new UserController.RegisterStaffInvitationRequest(
                " invite-token ", " Ana Doctora ", "securePass123"));

        assertEquals(200, result.getStatusCode().value());
        assertEquals(true, invitation.isUsed());
        verify(users).save(any(User.class));
        verify(staff).save(any());
        verify(onboarding).applyInvitationCompensation(eq(invitationId), any(), eq(clinicId));
        verify(doctors).save(any());
        verify(invitations).save(invitation);
        verify(invitations).findByTokenAndUsedFalse("invite-token");
    }

    @Test
    void staffRegistrationSkipsDoctorProfileForOtherRolesAndRejectsInvalidInvitations() {
        ClinicStaffInvitation invitation = ClinicStaffInvitation.builder().id(UUID.randomUUID())
                .clinicId(UUID.randomUUID()).email("assistant@example.test").role(StaffRole.ASSISTANT)
                .expiresAt(LocalDateTime.now().plusHours(1)).build();
        when(invitations.findByTokenAndUsedFalse("assistant-token")).thenReturn(Optional.of(invitation));
        when(users.existsByEmail(invitation.getEmail())).thenReturn(false);
        when(hasher.hash("securePass123")).thenReturn("hashed");

        controller.registerStaff(new UserController.RegisterStaffInvitationRequest(
                "assistant-token", "Asistente", "securePass123"));
        assertThrows(IllegalArgumentException.class, () -> controller.registerStaff(
                new UserController.RegisterStaffInvitationRequest(" ", "Nombre", "securePass123")));
        assertThrows(IllegalArgumentException.class, () -> controller.registerStaff(
                new UserController.RegisterStaffInvitationRequest("assistant-token", " ", "securePass123")));
        assertThrows(IllegalArgumentException.class, () -> controller.registerStaff(
                new UserController.RegisterStaffInvitationRequest("assistant-token", "Nombre", " ")));
        verify(doctors, never()).save(any());

        when(invitations.findByTokenAndUsedFalse("missing")).thenReturn(Optional.empty());
        assertThrows(IllegalArgumentException.class, () -> controller.registerStaff(
                new UserController.RegisterStaffInvitationRequest("missing", "Nombre", "securePass123")));
        ClinicStaffInvitation expired = ClinicStaffInvitation.builder().email("expired@example.test")
                .role(StaffRole.ASSISTANT).expiresAt(LocalDateTime.now().minusMinutes(1)).build();
        when(invitations.findByTokenAndUsedFalse("expired")).thenReturn(Optional.of(expired));
        assertThrows(IllegalStateException.class, () -> controller.registerStaff(
                new UserController.RegisterStaffInvitationRequest("expired", "Nombre", "securePass123")));

        ClinicStaffInvitation registered = ClinicStaffInvitation.builder().email("taken@example.test")
                .role(StaffRole.ASSISTANT).expiresAt(LocalDateTime.now().plusHours(1)).build();
        when(invitations.findByTokenAndUsedFalse("taken")).thenReturn(Optional.of(registered));
        when(users.existsByEmail("taken@example.test")).thenReturn(true);
        assertThrows(IllegalArgumentException.class, () -> controller.registerStaff(
                new UserController.RegisterStaffInvitationRequest("taken", "Nombre", "securePass123")));
    }

    @Test
    void passwordAndThemeUpdatesRequireAuthenticationAndPersistChanges() {
        User user = User.builder().id(UUID.randomUUID()).email("ana@example.test").passwordHash("old-hash")
                .themePreference(Theme.LIGHT).active(true).build();
        when(users.findByEmail("ana@example.test")).thenReturn(Optional.of(user));
        when(hasher.matches("old-password", "old-hash")).thenReturn(true);
        when(hasher.hash("new-password-123")).thenReturn("new-hash");

        assertEquals(401, controller.changePassword(new UserController.ChangePasswordRequest("x", "long password"))
                .getStatusCode().value());
        assertEquals(401, controller.updateTheme(new UserController.UpdateThemeRequest("DARK")).getStatusCode().value());
        authenticate("ana@example.test");
        assertThrows(IllegalArgumentException.class, () -> controller.changePassword(
                new UserController.ChangePasswordRequest(" ", "long password")));
        assertThrows(IllegalArgumentException.class, () -> controller.changePassword(
                new UserController.ChangePasswordRequest("old-password", "short")));
        assertEquals(200, controller.changePassword(new UserController.ChangePasswordRequest(
                "old-password", "new-password-123")).getStatusCode().value());
        assertEquals("new-hash", user.getPasswordHash());
        assertEquals(200, controller.updateTheme(new UserController.UpdateThemeRequest("dark")).getStatusCode().value());
        assertEquals(Theme.DARK, user.getThemePreference());
        assertThrows(IllegalArgumentException.class, () -> controller.updateTheme(
                new UserController.UpdateThemeRequest("blue")));
        verify(users, org.mockito.Mockito.times(2)).save(user);
    }

    private void authenticate(String email) {
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(email, "token", java.util.List.of()));
    }
}
