package com.jclinical.users.infra.adapters.in.web;

import com.jclinical.clinics.domain.model.Clinic;
import com.jclinical.clinics.domain.ports.in.ManageClinicUseCase;
import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.core.security.PlatformAccessDeniedException;
import com.jclinical.core.security.RecipientVerificationRequiredException;
import com.jclinical.core.security.StaffPermission;
import com.jclinical.staff.domain.model.StaffPermissionOverrideState;
import com.jclinical.staff.domain.model.StaffRole;
import com.jclinical.staff.domain.ports.in.ManageClinicStaffUseCase;
import com.jclinical.users.domain.model.Theme;
import com.jclinical.users.domain.model.User;
import com.jclinical.users.domain.ports.out.EmailSenderPort;
import com.jclinical.users.domain.ports.out.EventPublisherPort;
import com.jclinical.users.domain.ports.out.PasswordHasherPort;
import com.jclinical.users.domain.ports.out.UserPreRegistrationRepositoryPort;
import com.jclinical.users.domain.ports.out.UserRepositoryPort;
import com.jclinical.users.infra.adapters.out.UserEntity;
import com.jclinical.users.infra.config.UserDomainConfig;
import com.jclinical.users.domain.ports.in.GetUserProfileUseCase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UserSupportingAdaptersTest {

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void userMapperRoundTripsEveryPersistedFieldAndHandlesNullableThemes() {
        var mapper = new UserDomainConfig().userMapper();
        UUID id = UUID.randomUUID();
        User user = User.builder().id(id).email("ana@example.test").fullName("Ana Pérez").phone("555")
                .passwordHash("hash").avatarUrl("avatar").emailVerified(true).failedLoginAttempts(3)
                .themePreference(Theme.DARK).active(true).verificationToken("verify")
                .passwordResetTokenHash("reset-hash").platformAdmin(true).build();

        UserEntity entity = mapper.toEntity(user);
        assertEquals(id, entity.getId());
        assertEquals("DARK", entity.getThemePreference());
        assertTrue(entity.isPlatformAdmin());
        assertEquals("reset-hash", mapper.toDomain(entity).getPasswordResetTokenHash());
        assertEquals(Theme.DARK, mapper.toDomain(entity).getThemePreference());
        assertEquals("DARK", mapper.toResponse(user).themePreference());
        assertNull(mapper.toEntity(null));
        assertNull(mapper.toDomain(null));
        assertNull(mapper.toResponse(null));
        assertNull(mapper.toDomain(UserEntity.builder().themePreference(" ").build()).getThemePreference());
        assertNull(mapper.toResponse(User.builder().themePreference(null).build()).themePreference());
    }

    @Test
    void userDomainConfigurationExposesAllUseCaseServices() {
        UserDomainConfig config = new UserDomainConfig();
        UserRepositoryPort users = mock(UserRepositoryPort.class);
        UserPreRegistrationRepositoryPort preRegistrations = mock(UserPreRegistrationRepositoryPort.class);
        PasswordHasherPort hasher = mock(PasswordHasherPort.class);
        EmailSenderPort email = mock(EmailSenderPort.class);
        EventPublisherPort events = mock(EventPublisherPort.class);

        assertNotNull(config.registerUserService(users, preRegistrations, hasher, email));
        assertNotNull(config.resendVerificationCodeService(preRegistrations, email));
        assertNotNull(config.verifyUserEmailService(users, preRegistrations, events));
        assertNotNull(config.passwordResetService(users, hasher, email, "https://front.test///"));
        GetUserProfileUseCase profile = config.getUserProfileUseCase(users);
        assertNotNull(profile);
    }

    @Test
    void authMeResolvesOwnerFallbackAndEnabledStaffPermissions() {
        UserRepositoryPort users = mock(UserRepositoryPort.class);
        ManageClinicUseCase clinics = mock(ManageClinicUseCase.class);
        ManageClinicStaffUseCase staff = mock(ManageClinicStaffUseCase.class);
        AuthMeController controller = new AuthMeController(users, clinics, staff);
        UUID userId = UUID.randomUUID();
        UUID ownerClinicId = UUID.randomUUID();
        UUID staffClinicId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();
        User user = User.builder().id(userId).email("ana@example.test").fullName("Ana")
                .themePreference(null).active(true).build();
        Clinic ownerClinic = Clinic.builder().id(ownerClinicId).name("Clínica propietaria").build();
        Clinic staffClinic = Clinic.builder().id(staffClinicId).name("Clínica compartida").build();
        when(users.findByEmail(user.getEmail())).thenReturn(Optional.of(user));
        when(clinics.getClinicsByOwner(userId)).thenReturn(List.of(ownerClinic, staffClinic));
        when(staff.getActiveStaffByUserAndClinic(userId, ownerClinicId)).thenReturn(Optional.empty());
        when(staff.getActiveStaffByUserAndClinic(userId, staffClinicId)).thenReturn(Optional.of(
                new ManageClinicStaffUseCase.StaffSummary(staffId, staffClinicId, userId, StaffRole.ASSISTANT, "Ana")));
        when(staff.getPermissions(staffClinicId, staffId)).thenReturn(new ManageClinicStaffUseCase.PermissionSummary(
                staffId, StaffRole.ASSISTANT, List.of(
                new ManageClinicStaffUseCase.PermissionItem(StaffPermission.VIEW_PATIENTS,
                        StaffPermissionOverrideState.GRANTED, true),
                new ManageClinicStaffUseCase.PermissionItem(StaffPermission.MANAGE_AGENDA,
                        StaffPermissionOverrideState.REVOKED, false))));

        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                user.getEmail(), "token", List.of()));
        var response = controller.getMe();

        assertEquals(200, response.getStatusCode().value());
        assertEquals("LIGHT", response.getBody().themePreference());
        assertEquals("DOCTOR", response.getBody().clinics().get(0).role());
        assertEquals(List.of(), response.getBody().clinics().get(0).permissions());
        assertEquals("ASSISTANT", response.getBody().clinics().get(1).role());
        assertEquals(List.of("VIEW_PATIENTS"), response.getBody().clinics().get(1).permissions());
    }

    @Test
    void authMeRejectsMissingAuthenticationAndUnknownUser() {
        AuthMeController controller = new AuthMeController(mock(UserRepositoryPort.class),
                mock(ManageClinicUseCase.class), mock(ManageClinicStaffUseCase.class));
        assertThrows(IllegalStateException.class, controller::getMe);
        UserRepositoryPort users = mock(UserRepositoryPort.class);
        when(users.findByEmail("nobody@example.test")).thenReturn(Optional.empty());
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                "nobody@example.test", "token", List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new AuthMeController(users, mock(ManageClinicUseCase.class), mock(ManageClinicStaffUseCase.class)).getMe());
    }

    @Test
    void globalExceptionHandlerReportsAnExceededLimitAsConflictWithUsageAndCap() {
        var response = new GlobalExceptionHandler().handlePlanLimitExceeded(
                new com.jclinical.core.plan.PlanLimitExceededException(
                        com.jclinical.core.plan.PlanLimitType.STORAGE, 100, 90));

        assertEquals(409, response.getStatusCode().value());
        assertEquals("PLAN_LIMIT_EXCEEDED", response.getBody().get("code"));
        assertEquals("STORAGE", response.getBody().get("limitType"));
        assertEquals(100L, response.getBody().get("limit"));
        assertEquals(90L, response.getBody().get("current"));
    }

    @Test
    void globalExceptionHandlerReportsALapsedPlanAsAReadOnlyConflict() {
        var response = new GlobalExceptionHandler().handlePlanReadOnly(new com.jclinical.core.plan.PlanReadOnlyException());

        assertEquals(409, response.getStatusCode().value());
        assertEquals("PLAN_LAPSED_READ_ONLY", response.getBody().get("code"));
        assertTrue(response.getBody().get("message").toString().contains("solo lectura"));
    }

    @Test
    void globalExceptionHandlerReportsAFeatureOutsideThePlanAsConflictWithTheRequiredPlan() {
        var response = new GlobalExceptionHandler().handlePlanFeatureNotIncluded(
                new com.jclinical.core.plan.PlanFeatureNotIncludedException(
                        StaffPermission.MANAGE_ACCOUNTING, com.jclinical.core.plan.ClinicPlanCode.PRO));

        assertEquals(409, response.getStatusCode().value());
        assertEquals("PLAN_FEATURE_NOT_INCLUDED", response.getBody().get("code"));
        assertEquals("PRO", response.getBody().get("requiredPlan"));
        assertEquals("MANAGE_ACCOUNTING", response.getBody().get("permission"));
        assertTrue(response.getBody().get("message").toString().contains("Pro"));
    }

    @Test
    void globalExceptionHandlerMapsExpectedStatusAndDoesNotLeakUnexpectedErrors() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        var clinicDenied = handler.handleClinicAccessDeniedException(new ClinicAccessDeniedException("sin clínica"));
        var platformDenied = handler.handlePlatformAccessDeniedException(new PlatformAccessDeniedException("sin rol global"));
        var verificationRequired = handler.handleRecipientVerificationRequiredException(
                new RecipientVerificationRequiredException("verifica correo"));
        var invalid = handler.handleIllegalArgumentException(new IllegalArgumentException("dato inválido"));
        var illegalState = handler.handleIllegalStateException(new IllegalStateException("estado inválido"));
        var unexpected = handler.handleGenericException(new RuntimeException("secret internals"));

        assertEquals(403, clinicDenied.getStatusCode().value());
        assertEquals("sin clínica", clinicDenied.getBody().get("message"));
        assertEquals(403, platformDenied.getStatusCode().value());
        assertEquals(428, verificationRequired.getStatusCode().value());
        assertEquals("RECIPIENT_VERIFICATION_REQUIRED", verificationRequired.getBody().get("code"));
        assertEquals(400, invalid.getStatusCode().value());
        assertEquals(400, illegalState.getStatusCode().value());
        assertEquals(500, unexpected.getStatusCode().value());
        assertFalse(unexpected.getBody().get("message").toString().contains("secret internals"));
        assertTrue(unexpected.getBody().containsKey("timestamp"));
    }
}
