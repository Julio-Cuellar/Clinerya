package com.jclinical.users.domain.service;

import com.jclinical.users.domain.model.Theme;
import com.jclinical.users.domain.model.User;
import com.jclinical.users.domain.model.UserPreRegistration;
import com.jclinical.users.domain.model.events.UserEvents.UserEmailVerifiedEvent;
import com.jclinical.users.domain.ports.out.EventPublisherPort;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VerifyUserEmailServiceTest {

    @Mock
    private UserRepositoryPort userRepository;
    @Mock
    private UserPreRegistrationRepositoryPort preRegistrationRepository;
    @Mock
    private EventPublisherPort eventPublisher;

    @InjectMocks
    private VerifyUserEmailService service;

    private UserPreRegistration preRegistration(LocalDateTime expiresAt) {
        return UserPreRegistration.builder()
                .id(UUID.randomUUID())
                .email("ana@clinerya.test")
                .fullName("Ana Perez")
                .passwordHash("hash-bcrypt")
                .clinicName("Clinica Sol")
                .verificationToken("ABC123")
                .verificationTokenExpiresAt(expiresAt)
                .build();
    }

    @Test
    void rejectsBlankOrNullToken() {
        assertThrows(IllegalArgumentException.class, () -> service.verifyEmail("ana@clinerya.test", null));
        assertThrows(IllegalArgumentException.class, () -> service.verifyEmail("ana@clinerya.test", "   "));
        verifyNoInteractions(preRegistrationRepository, userRepository, eventPublisher);
    }

    @Test
    void rejectsBlankOrNullEmail() {
        assertThrows(IllegalArgumentException.class, () -> service.verifyEmail(null, "ABC123"));
        assertThrows(IllegalArgumentException.class, () -> service.verifyEmail("  ", "ABC123"));
        verifyNoInteractions(preRegistrationRepository, userRepository, eventPublisher);
    }

    @Test
    void returnsFalseWhenTokenDoesNotMatchAnyPreRegistration() {
        when(preRegistrationRepository.findByVerificationToken("ZZZ999")).thenReturn(Optional.empty());

        assertFalse(service.verifyEmail("ana@clinerya.test", "zzz999"));

        verify(userRepository, never()).save(any());
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void returnsFalseWhenTokenBelongsToAnotherEmail() {
        UserPreRegistration other = preRegistration(LocalDateTime.now().plusMinutes(10));
        when(preRegistrationRepository.findByVerificationToken("ABC123")).thenReturn(Optional.of(other));

        assertFalse(service.verifyEmail("intruso@clinerya.test", "ABC123"));

        verify(userRepository, never()).save(any());
        verify(preRegistrationRepository, never()).deleteById(any());
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void failsWhenTokenHasExpired() {
        UserPreRegistration expired = preRegistration(LocalDateTime.now().minusMinutes(1));
        when(preRegistrationRepository.findByVerificationToken("ABC123")).thenReturn(Optional.of(expired));

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> service.verifyEmail("ana@clinerya.test", "ABC123"));

        assertTrue(ex.getMessage().contains("expirado"));
        verify(userRepository, never()).save(any());
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void promotesPreRegistrationToActiveUserAndPublishesEvent() {
        UserPreRegistration preReg = preRegistration(LocalDateTime.now().plusMinutes(10));
        when(preRegistrationRepository.findByVerificationToken("ABC123")).thenReturn(Optional.of(preReg));
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));

        boolean verified = service.verifyEmail("  ANA@clinerya.test ", " abc123 ");

        assertTrue(verified);
        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(userCaptor.capture());
        User user = userCaptor.getValue();
        assertEquals(preReg.getId(), user.getId());
        assertEquals("ana@clinerya.test", user.getEmail());
        assertEquals("hash-bcrypt", user.getPasswordHash());
        assertTrue(user.isActive());
        assertTrue(user.isEmailVerified());
        assertEquals(Theme.LIGHT, user.getThemePreference());
        assertFalse(user.isPlatformAdmin());

        verify(preRegistrationRepository).deleteById(preReg.getId());
        ArgumentCaptor<Object> eventCaptor = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher).publish(eventCaptor.capture());
        UserEmailVerifiedEvent event = (UserEmailVerifiedEvent) eventCaptor.getValue();
        assertEquals(preReg.getId(), event.userId());
        assertEquals("Clinica Sol", event.clinicName());
        assertEquals("Ana Perez", event.fullName());
    }
}
