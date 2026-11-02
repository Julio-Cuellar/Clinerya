package com.jclinical.users.domain.service;

import com.jclinical.users.domain.model.Theme;
import com.jclinical.users.domain.model.User;
import com.jclinical.users.domain.model.UserPreRegistration;
import com.jclinical.users.domain.ports.in.RegisterUserUseCase.RegisterUserCommand;
import com.jclinical.users.domain.ports.out.EmailSenderPort;
import com.jclinical.users.domain.ports.out.PasswordHasherPort;
import com.jclinical.users.domain.ports.out.UserPreRegistrationRepositoryPort;
import com.jclinical.users.domain.ports.out.UserRepositoryPort;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RegisterUserServiceTest {

    @Mock
    private UserRepositoryPort userRepository;
    @Mock
    private UserPreRegistrationRepositoryPort preRegistrationRepository;
    @Mock
    private PasswordHasherPort passwordHasher;
    @Mock
    private EmailSenderPort emailSender;

    @InjectMocks
    private RegisterUserService service;

    private RegisterUserCommand command() {
        return new RegisterUserCommand("  Ana@Clinerya.Test ", "password-seguro", "Ana Perez", "Clinica Sol");
    }

    @Test
    void rejectsEmailThatIsAlreadyRegistered() {
        when(userRepository.existsByEmail("ana@clinerya.test")).thenReturn(true);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> service.registerUser(command()));

        assertEquals("El correo electrónico ya está registrado", ex.getMessage());
        verifyNoInteractions(preRegistrationRepository, passwordHasher, emailSender);
    }

    @Test
    void createsPreRegistrationWithHashedPasswordAndSendsVerificationCode() {
        when(userRepository.existsByEmail("ana@clinerya.test")).thenReturn(false);
        when(preRegistrationRepository.findByEmail("ana@clinerya.test")).thenReturn(Optional.empty());
        when(passwordHasher.hash("password-seguro")).thenReturn("hash-bcrypt");

        User transientUser = service.registerUser(command());

        ArgumentCaptor<UserPreRegistration> captor = ArgumentCaptor.forClass(UserPreRegistration.class);
        verify(preRegistrationRepository).save(captor.capture());
        UserPreRegistration saved = captor.getValue();
        assertEquals("ana@clinerya.test", saved.getEmail());
        assertEquals("hash-bcrypt", saved.getPasswordHash());
        assertEquals("Clinica Sol", saved.getClinicName());
        assertTrue(saved.getVerificationToken().matches("[A-Z0-9]{6}"));
        assertTrue(saved.getVerificationTokenExpiresAt().isAfter(LocalDateTime.now().plusMinutes(14)));
        assertTrue(saved.getVerificationTokenExpiresAt().isBefore(LocalDateTime.now().plusMinutes(16)));

        verify(emailSender).sendVerificationCode(
                eq("ana@clinerya.test"), eq("Ana Perez"), eq(saved.getVerificationToken()),
                eq(saved.getVerificationTokenExpiresAt()));
        verify(userRepository, never()).save(any());

        assertEquals(saved.getId(), transientUser.getId());
        assertEquals("ana@clinerya.test", transientUser.getEmail());
        assertFalse(transientUser.isActive());
        assertFalse(transientUser.isEmailVerified());
        assertEquals(Theme.LIGHT, transientUser.getThemePreference());
        assertEquals(0, transientUser.getFailedLoginAttempts());
    }

    @Test
    void doesNotExposePasswordHashInReturnedUser() {
        when(passwordHasher.hash(anyString())).thenReturn("hash-bcrypt");

        User transientUser = service.registerUser(command());

        assertEquals(null, transientUser.getPasswordHash());
    }

    @Test
    void replacesPreviousPreRegistrationForSameEmail() {
        UUID previousId = UUID.randomUUID();
        UserPreRegistration previous = UserPreRegistration.builder().id(previousId).email("ana@clinerya.test").build();
        when(preRegistrationRepository.findByEmail("ana@clinerya.test")).thenReturn(Optional.of(previous));
        when(passwordHasher.hash(anyString())).thenReturn("hash-bcrypt");

        service.registerUser(command());

        verify(preRegistrationRepository).deleteById(previousId);
        verify(preRegistrationRepository).save(any(UserPreRegistration.class));
    }

    @Test
    void commandValidatesRequiredFieldsAndNormalizesEmail() {
        assertThrows(IllegalArgumentException.class,
                () -> new RegisterUserCommand(" ", "password-seguro", "Ana", "Clinica"));
        assertThrows(IllegalArgumentException.class,
                () -> new RegisterUserCommand(null, "password-seguro", "Ana", "Clinica"));
        assertThrows(IllegalArgumentException.class,
                () -> new RegisterUserCommand("a@b.test", "corta", "Ana", "Clinica"));
        assertThrows(IllegalArgumentException.class,
                () -> new RegisterUserCommand("a@b.test", null, "Ana", "Clinica"));
        assertThrows(IllegalArgumentException.class,
                () -> new RegisterUserCommand("a@b.test", "password-seguro", " ", "Clinica"));
        assertThrows(IllegalArgumentException.class,
                () -> new RegisterUserCommand("a@b.test", "password-seguro", "Ana", null));

        assertEquals("ana@clinerya.test", command().email());
    }
}
