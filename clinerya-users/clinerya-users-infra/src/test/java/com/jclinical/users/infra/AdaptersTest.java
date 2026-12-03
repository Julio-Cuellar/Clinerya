package com.jclinical.users.infra;

import com.jclinical.users.domain.model.User;
import com.jclinical.users.domain.ports.out.UserRepositoryPort;
import com.jclinical.users.infra.adapters.out.BCryptPasswordHasher;
import com.jclinical.users.infra.adapters.out.ConfigurableEmailSender;
import com.jclinical.users.infra.adapters.out.SpringEventPublisher;
import com.jclinical.users.infra.security.CurrentUserResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.context.ApplicationEventPublisher;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdaptersTest {

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void hashesPasswordsAndRejectsNulls() {
        BCryptPasswordHasher hasher = new BCryptPasswordHasher();
        String hash = hasher.hash("correct horse battery staple");
        assertNotEquals("correct horse battery staple", hash);
        assertTrue(hasher.matches("correct horse battery staple", hash));
        assertFalse(hasher.matches("wrong", hash));
        assertFalse(hasher.matches(null, hash));
        assertFalse(hasher.matches("secret", null));
        assertThrows(IllegalArgumentException.class, () -> hasher.hash(null));
    }

    @Test
    void publishesNonNullEventsOnly() {
        ApplicationEventPublisher delegate = mock(ApplicationEventPublisher.class);
        SpringEventPublisher publisher = new SpringEventPublisher(delegate);
        Object event = new Object();
        publisher.publish(event);
        publisher.publish(null);
        verify(delegate).publishEvent(event);
        verify(delegate, never()).publishEvent((Object) null);
    }

    @Test
    void resolvesAuthenticatedUserByEmailAndExposesItsId() {
        UserRepositoryPort users = mock(UserRepositoryPort.class);
        CurrentUserResolver resolver = new CurrentUserResolver(users);
        UUID userId = UUID.randomUUID();
        User user = User.builder().id(userId).email("ana@example.com").build();
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated("ana@example.com", "token", java.util.List.of()));
        when(users.findByEmail("ana@example.com")).thenReturn(Optional.of(user));
        assertEquals(user, resolver.getCurrentUser());
        assertEquals(userId, resolver.getCurrentUserId());
        assertEquals("ana@example.com", resolver.getCurrentUserEmail());

        when(users.findByEmail("ana@example.com")).thenReturn(Optional.empty());
        assertThrows(IllegalArgumentException.class, resolver::getCurrentUser);
        SecurityContextHolder.clearContext();
        assertThrows(IllegalStateException.class, resolver::getCurrentUserId);
        assertThrows(IllegalStateException.class, resolver::getCurrentUserEmail);
    }

    @Test
    void skipsEmailDeliveryWhenDisabledAndSendsEachMessageWhenEnabled() {
        JavaMailSender mail = mock(JavaMailSender.class);
        ConfigurableEmailSender sender = new ConfigurableEmailSender(mail);
        LocalDateTime expiry = LocalDateTime.of(2026, 12, 3, 15, 30);
        sender.sendVerificationCode("ana@example.com", "Ana", "123456", expiry);
        sender.sendStaffInvitation("ana@example.com", "DOCTOR", "https://invite.test", expiry);
        sender.sendPasswordReset("ana@example.com", "Ana", "https://reset.test", expiry);
        sender.sendShareRecipientVerificationCode("ana@example.com", "654321", expiry);
        verify(mail, never()).send(any(SimpleMailMessage.class));

        ReflectionTestUtils.setField(sender, "emailEnabled", true);
        ReflectionTestUtils.setField(sender, "fromAddress", "noreply@example.com");
        sender.sendVerificationCode("ana@example.com", "Ana", "123456", expiry);
        sender.sendStaffInvitation("ana@example.com", "DOCTOR", "https://invite.test", expiry);
        sender.sendPasswordReset("ana@example.com", "Ana", "https://reset.test", expiry);
        sender.sendShareRecipientVerificationCode("ana@example.com", "654321", expiry);
        org.mockito.ArgumentCaptor<SimpleMailMessage> captor = org.mockito.ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail, org.mockito.Mockito.times(4)).send(captor.capture());
        assertEquals("noreply@example.com", captor.getAllValues().getFirst().getFrom());
        assertEquals("ana@example.com", captor.getAllValues().getFirst().getTo()[0]);
        assertTrue(captor.getAllValues().get(0).getText().contains("123456"));
        assertTrue(captor.getAllValues().get(1).getText().contains("https://invite.test"));
        assertTrue(captor.getAllValues().get(2).getText().contains("https://reset.test"));
        assertTrue(captor.getAllValues().get(3).getText().contains("654321"));
    }

    @Test
    void wrapsEmailProviderFailuresWithActionableExceptions() {
        JavaMailSender mail = mock(JavaMailSender.class);
        org.mockito.Mockito.doThrow(new IllegalStateException("smtp offline")).when(mail).send(any(SimpleMailMessage.class));
        ConfigurableEmailSender sender = new ConfigurableEmailSender(mail);
        ReflectionTestUtils.setField(sender, "emailEnabled", true);
        LocalDateTime expiry = LocalDateTime.now().plusMinutes(5);
        assertTrue(assertThrows(IllegalStateException.class, () -> sender.sendVerificationCode("a@b.test", "A", "111111", expiry)).getMessage().contains("No se pudo enviar el correo de verificación"));
        assertTrue(assertThrows(IllegalStateException.class, () -> sender.sendStaffInvitation("a@b.test", "DOCTOR", "url", expiry)).getMessage().contains("No se pudo enviar la invitacion por correo"));
        assertTrue(assertThrows(IllegalStateException.class, () -> sender.sendPasswordReset("a@b.test", "A", "url", expiry)).getMessage().contains("No se pudo enviar el correo de recuperación"));
        assertTrue(assertThrows(IllegalStateException.class, () -> sender.sendShareRecipientVerificationCode("a@b.test", "111111", expiry)).getMessage().contains("No se pudo enviar el código de verificación"));
    }
}
