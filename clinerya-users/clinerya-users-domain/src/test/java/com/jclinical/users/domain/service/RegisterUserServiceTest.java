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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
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

    // ---- CLINYA-96: validación de correo y nombres en el registro ----

    private static String emailOfLength(int length) {
        // 64 + "@" + dominio de etiquetas de hasta 63 caracteres
        String local = "a".repeat(64);
        int domainLength = length - local.length() - 1;
        StringBuilder domain = new StringBuilder();
        while (domain.length() < domainLength) {
            int remaining = domainLength - domain.length();
            if (domain.length() > 0) {
                domain.append('.');
                remaining--;
            }
            domain.append("b".repeat(Math.min(63, remaining)));
        }
        return local + "@" + domain;
    }

    private static IllegalArgumentException rejected(String email, String fullName, String clinicName) {
        return assertThrows(IllegalArgumentException.class,
                () -> new RegisterUserCommand(email, "password-seguro", fullName, clinicName));
    }

    @ParameterizedTest
    @ValueSource(strings = {"noesemail", "sin-arroba.com", "dos@@arrobas.com", "a@b@c.com", "@dominio.com",
            "usuario@", "usuario@dominio", "usuario@.com", "usuario@dominio.", "usuario@dom..inio.com",
            "con espacio@dominio.com", "usuario@dom inio.com", "usu\tario@dominio.com"})
    void rejectsEmailsWithInvalidFormat(String email) {
        IllegalArgumentException ex = rejected(email, "Ana Perez", "Clinica Sol");

        assertEquals("El correo electrónico no tiene un formato válido", ex.getMessage());
    }

    @Test
    void acceptsEmailOfExactly254CharactersAndRejects255() {
        String atLimit = emailOfLength(254);
        assertEquals(254, atLimit.length());

        assertEquals(atLimit, new RegisterUserCommand(atLimit, "password-seguro", "Ana", "Clinica").email());

        String overLimit = emailOfLength(255);
        assertEquals(255, overLimit.length());
        IllegalArgumentException ex = rejected(overLimit, "Ana", "Clinica");
        assertEquals("El correo electrónico no puede superar los 254 caracteres", ex.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = {"ana@clinerya.test", "ana.perez+citas@sub.dominio.com.mx", "  Ana@Clinerya.Test  ",
            "a_b-c@x-y.io"})
    void acceptsReasonableEmailsAndNormalizesThem(String email) {
        RegisterUserCommand command = new RegisterUserCommand(email, "password-seguro", "Ana", "Clinica");

        assertEquals(email.trim().toLowerCase(), command.email());
    }

    @ParameterizedTest
    @ValueSource(strings = {"<script>alert(1)</script>", "Ana <b>Perez</b>", "Ana > Perez", "<", ">"})
    void rejectsFullNameWithHtmlCharacters(String fullName) {
        IllegalArgumentException ex = rejected("ana@clinerya.test", fullName, "Clinica Sol");

        assertEquals("El nombre completo no puede contener los caracteres < o >", ex.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = {"<img src=x onerror=alert(1)>", "Clinica <i>Sol</i>", "Sol > Luna", "<", ">"})
    void rejectsClinicNameWithHtmlCharacters(String clinicName) {
        IllegalArgumentException ex = rejected("ana@clinerya.test", "Ana Perez", clinicName);

        assertEquals("El nombre de la clínica no puede contener los caracteres < o >", ex.getMessage());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t", " \n "})
    void rejectsEmptyOrBlankNames(String blank) {
        assertEquals("El nombre completo es obligatorio", rejected("ana@clinerya.test", blank, "Clinica").getMessage());
        assertEquals("El nombre de la clínica es obligatorio", rejected("ana@clinerya.test", "Ana", blank).getMessage());
    }

    @Test
    void acceptsNamesOfExactly150CharactersAndRejects151() {
        String atLimit = "a".repeat(150);
        RegisterUserCommand ok = new RegisterUserCommand("ana@clinerya.test", "password-seguro", atLimit, atLimit);
        assertEquals(atLimit, ok.fullName());
        assertEquals(atLimit, ok.clinicName());

        String over = "a".repeat(151);
        assertEquals("El nombre completo no puede superar los 150 caracteres",
                rejected("ana@clinerya.test", over, "Clinica").getMessage());
        assertEquals("El nombre de la clínica no puede superar los 150 caracteres",
                rejected("ana@clinerya.test", "Ana", over).getMessage());
    }

    @Test
    void lengthLimitIsMeasuredAfterTrimmingAndNamesAreStoredTrimmed() {
        String padded = "  " + "a".repeat(150) + "  ";

        RegisterUserCommand command = new RegisterUserCommand("ana@clinerya.test", "password-seguro", padded, padded);

        assertEquals("a".repeat(150), command.fullName());
        assertEquals("a".repeat(150), command.clinicName());
    }

    @Test
    void acceptsNamesWithAccentsApostrophesAndDots() {
        RegisterUserCommand command = new RegisterUserCommand(
                "ana@clinerya.test", "password-seguro", "Dra. María O'Connor-Peña", "Clínica Niño Jesús & Asociados");

        assertEquals("Dra. María O'Connor-Peña", command.fullName());
        assertEquals("Clínica Niño Jesús & Asociados", command.clinicName());
    }

    @Test
    void keepsExistingPasswordRules() {
        assertEquals("La contraseña debe tener al menos 8 caracteres",
                assertThrows(IllegalArgumentException.class,
                        () -> new RegisterUserCommand("ana@clinerya.test", "corta", "Ana", "Clinica")).getMessage());
        assertEquals("La contraseña debe tener al menos 8 caracteres",
                assertThrows(IllegalArgumentException.class,
                        () -> new RegisterUserCommand("ana@clinerya.test", "        ", "Ana", "Clinica")).getMessage());
    }

    @Test
    void invalidRegistrationNeverReachesTheService() {
        // El comando inválido no puede construirse, así que ningún puerto se invoca.
        rejected("noesemail", "<script>alert(1)</script>", "<img onerror=x>");

        verifyNoInteractions(userRepository, preRegistrationRepository, passwordHasher, emailSender);
    }
}
