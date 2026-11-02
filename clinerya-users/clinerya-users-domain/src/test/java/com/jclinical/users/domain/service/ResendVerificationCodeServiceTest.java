package com.jclinical.users.domain.service;

import com.jclinical.users.domain.model.UserPreRegistration;
import com.jclinical.users.domain.ports.out.EmailSenderPort;
import com.jclinical.users.domain.ports.out.UserPreRegistrationRepositoryPort;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ResendVerificationCodeServiceTest {

    @Mock
    private UserPreRegistrationRepositoryPort preRegistrationRepository;
    @Mock
    private EmailSenderPort emailSender;

    @InjectMocks
    private ResendVerificationCodeService service;

    @Test
    void returnsFalseForNullOrBlankEmailWithoutTouchingPorts() {
        assertFalse(service.resendVerificationCode(null));
        assertFalse(service.resendVerificationCode("   "));

        verifyNoInteractions(preRegistrationRepository, emailSender);
    }

    @Test
    void returnsFalseWhenThereIsNoPendingPreRegistration() {
        when(preRegistrationRepository.findByEmail("ana@clinerya.test")).thenReturn(Optional.empty());

        assertFalse(service.resendVerificationCode("ana@clinerya.test"));

        verifyNoInteractions(emailSender);
    }

    @Test
    void issuesNewCodeWithFreshExpirationAndSendsIt() {
        UserPreRegistration preReg = UserPreRegistration.builder()
                .id(UUID.randomUUID())
                .email("ana@clinerya.test")
                .fullName("Ana Perez")
                .verificationToken("VIEJO1")
                .verificationTokenExpiresAt(LocalDateTime.now().minusHours(1))
                .build();
        when(preRegistrationRepository.findByEmail("ana@clinerya.test")).thenReturn(Optional.of(preReg));

        boolean resent = service.resendVerificationCode("  ANA@clinerya.test ");

        assertTrue(resent);
        assertNotEquals("VIEJO1", preReg.getVerificationToken());
        assertTrue(preReg.getVerificationToken().matches("[A-Z0-9]{6}"));
        assertTrue(preReg.getVerificationTokenExpiresAt().isAfter(LocalDateTime.now().plusMinutes(14)));
        verify(preRegistrationRepository).save(preReg);
        verify(emailSender).sendVerificationCode(
                eq("ana@clinerya.test"), eq("Ana Perez"), eq(preReg.getVerificationToken()),
                eq(preReg.getVerificationTokenExpiresAt()));
    }

    @Test
    void doesNotSendEmailWhenNothingWasSaved() {
        when(preRegistrationRepository.findByEmail("nadie@clinerya.test")).thenReturn(Optional.empty());

        service.resendVerificationCode("nadie@clinerya.test");

        verify(preRegistrationRepository, org.mockito.Mockito.never()).save(any());
    }
}
