package com.jclinical.users.domain.service;

import com.jclinical.users.domain.model.User;
import com.jclinical.users.domain.ports.out.EmailSenderPort;
import com.jclinical.users.domain.ports.out.PasswordHasherPort;
import com.jclinical.users.domain.ports.out.UserRepositoryPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PasswordResetServiceTest {

    private static final String FRONTEND_URL = "https://app.clinerya.test";

    @Mock
    private UserRepositoryPort userRepository;
    @Mock
    private PasswordHasherPort passwordHasher;
    @Mock
    private EmailSenderPort emailSender;

    private PasswordResetService service;

    @BeforeEach
    void setUp() {
        service = new PasswordResetService(userRepository, passwordHasher, emailSender, FRONTEND_URL + "//");
    }

    private User activeUser() {
        return User.builder()
                .id(UUID.randomUUID())
                .email("ana@clinerya.test")
                .fullName("Ana Perez")
                .active(true)
                .passwordHash("hash-anterior")
                .failedLoginAttempts(3)
                .build();
    }

    // ---------- requestReset ----------

    @Test
    void requestResetIgnoresNullOrBlankEmail() {
        service.requestReset(null);
        service.requestReset("  ");

        verifyNoInteractions(userRepository, emailSender);
    }

    @Test
    void requestResetDoesNothingForUnknownEmail() {
        when(userRepository.findByEmail("nadie@clinerya.test")).thenReturn(Optional.empty());

        service.requestReset(" Nadie@Clinerya.test ");

        verify(userRepository, never()).save(any());
        verifyNoInteractions(emailSender);
    }

    @Test
    void requestResetDoesNothingForInactiveUser() {
        User inactive = activeUser();
        inactive.setActive(false);
        when(userRepository.findByEmail("ana@clinerya.test")).thenReturn(Optional.of(inactive));

        service.requestReset("ana@clinerya.test");

        verify(userRepository, never()).save(any());
        verifyNoInteractions(emailSender);
    }

    @Test
    void requestResetStoresOnlyTheTokenHashAndEmailsTheRawToken() {
        User user = activeUser();
        when(userRepository.findByEmail("ana@clinerya.test")).thenReturn(Optional.of(user));

        service.requestReset("ANA@clinerya.test");

        ArgumentCaptor<String> urlCaptor = ArgumentCaptor.forClass(String.class);
        verify(emailSender).sendPasswordReset(
                org.mockito.ArgumentMatchers.eq("ana@clinerya.test"),
                org.mockito.ArgumentMatchers.eq("Ana Perez"),
                urlCaptor.capture(),
                org.mockito.ArgumentMatchers.eq(user.getPasswordResetTokenExpiresAt()));
        String url = urlCaptor.getValue();
        assertTrue(url.startsWith(FRONTEND_URL + "/reset-password?token="), url);
        String rawToken = url.substring(url.indexOf("token=") + "token=".length());

        assertNotNull(user.getPasswordResetTokenHash());
        assertNotEquals(rawToken, user.getPasswordResetTokenHash());
        assertTrue(user.getPasswordResetTokenExpiresAt().isAfter(LocalDateTime.now().plusMinutes(29)));
        assertTrue(user.getPasswordResetTokenExpiresAt().isBefore(LocalDateTime.now().plusMinutes(31)));
        verify(userRepository).save(user);
    }

    @Test
    void eachRequestProducesADifferentToken() {
        User user = activeUser();
        when(userRepository.findByEmail("ana@clinerya.test")).thenReturn(Optional.of(user));

        service.requestReset("ana@clinerya.test");
        String firstHash = user.getPasswordResetTokenHash();
        service.requestReset("ana@clinerya.test");

        assertNotEquals(firstHash, user.getPasswordResetTokenHash());
    }

    // ---------- resetPassword ----------

    @Test
    void resetPasswordRejectsInvalidRequests() {
        assertThrows(IllegalArgumentException.class, () -> service.resetPassword(null, "password-nueva"));
        assertThrows(IllegalArgumentException.class, () -> service.resetPassword("  ", "password-nueva"));
        assertThrows(IllegalArgumentException.class, () -> service.resetPassword("token", null));
        assertThrows(IllegalArgumentException.class, () -> service.resetPassword("token", "corta"));

        verifyNoInteractions(userRepository, passwordHasher);
    }

    @Test
    void resetPasswordRejectsUnknownToken() {
        when(userRepository.findByPasswordResetTokenHash(anyString())).thenReturn(Optional.empty());

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.resetPassword("token-desconocido", "password-nueva"));

        assertTrue(ex.getMessage().contains("inválido"));
        verify(userRepository, never()).save(any());
    }

    @Test
    void resetPasswordWithTokenFromEmailChangesPasswordAndConsumesToken() {
        User user = activeUser();
        when(userRepository.findByEmail("ana@clinerya.test")).thenReturn(Optional.of(user));
        service.requestReset("ana@clinerya.test");
        ArgumentCaptor<String> urlCaptor = ArgumentCaptor.forClass(String.class);
        verify(emailSender).sendPasswordReset(anyString(), anyString(), urlCaptor.capture(), any());
        String rawToken = urlCaptor.getValue().substring(urlCaptor.getValue().indexOf("token=") + 6);
        when(userRepository.findByPasswordResetTokenHash(user.getPasswordResetTokenHash())).thenReturn(Optional.of(user));
        when(passwordHasher.hash("password-nueva")).thenReturn("hash-nuevo");

        service.resetPassword(rawToken, "password-nueva");

        assertEquals("hash-nuevo", user.getPasswordHash());
        assertNull(user.getPasswordResetTokenHash());
        assertNull(user.getPasswordResetTokenExpiresAt());
        assertEquals(0, user.getFailedLoginAttempts());
    }

    @Test
    void resetPasswordFailsWhenTokenHasExpired() {
        User user = activeUser();
        user.issuePasswordReset("hash-del-token", 30);
        user.setPasswordResetTokenExpiresAt(LocalDateTime.now().minusMinutes(1));
        when(userRepository.findByPasswordResetTokenHash(anyString())).thenReturn(Optional.of(user));

        assertThrows(IllegalStateException.class, () -> service.resetPassword("cualquiera", "password-nueva"));

        assertEquals("hash-anterior", user.getPasswordHash());
        verify(userRepository, never()).save(any());
    }
}
