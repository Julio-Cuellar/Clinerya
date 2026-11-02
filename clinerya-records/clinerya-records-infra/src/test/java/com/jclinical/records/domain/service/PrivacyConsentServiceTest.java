package com.jclinical.records.domain.service;

import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.core.security.PatientAccessAuthorizationPort;
import com.jclinical.core.security.PatientAccessAuthorizationPort.AccessDecision;
import com.jclinical.core.security.PatientAccessAuthorizationPort.AccessLevel;
import com.jclinical.records.domain.model.PrivacyConsent;
import com.jclinical.records.domain.ports.in.ManagePrivacyConsentUseCase.SignConsentCommand;
import com.jclinical.records.domain.ports.out.PatientValidatorPort;
import com.jclinical.records.domain.ports.out.PrivacyConsentRepositoryPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PrivacyConsentServiceTest {

    @Mock private PrivacyConsentRepositoryPort consentRepository;
    @Mock private PatientValidatorPort patientValidator;
    @Mock private PatientAccessAuthorizationPort accessAuthorization;

    private PrivacyConsentService service;

    private final UUID clinicId = UUID.randomUUID();
    private final UUID patientId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = new PrivacyConsentService(consentRepository, patientValidator, accessAuthorization);
    }

    private void givenAccess(AccessLevel level) {
        when(patientValidator.existsByIdAndClinicId(patientId, clinicId)).thenReturn(true);
        when(accessAuthorization.resolveAccess(userId, clinicId, patientId)).thenReturn(new AccessDecision(level, false));
    }

    private SignConsentCommand command(String signer, String signature) {
        return new SignConsentCommand("Aviso de privacidad v1", signer, signature, "10.0.0.1", "JUnit");
    }

    private String sha256(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void saveRejectsPatientOutsideClinic() {
        when(patientValidator.existsByIdAndClinicId(patientId, clinicId)).thenReturn(false);

        assertThrows(IllegalArgumentException.class,
                () -> service.saveConsent(patientId, clinicId, command("Ana", "firma"), userId));

        verifyNoInteractions(consentRepository, accessAuthorization);
    }

    @Test
    void saveRequiresWriteAccess() {
        givenAccess(AccessLevel.READ_ONLY);

        assertThrows(ClinicAccessDeniedException.class,
                () -> service.saveConsent(patientId, clinicId, command("Ana", "firma"), userId));

        verify(consentRepository, never()).save(any());
    }

    @Test
    void saveRequiresSignerNameAndSignature() {
        givenAccess(AccessLevel.READ_WRITE);

        assertThrows(IllegalArgumentException.class,
                () -> service.saveConsent(patientId, clinicId, command(null, "firma"), userId));
        assertThrows(IllegalArgumentException.class,
                () -> service.saveConsent(patientId, clinicId, command("   ", "firma"), userId));
        assertThrows(IllegalArgumentException.class,
                () -> service.saveConsent(patientId, clinicId, command("Ana", null), userId));
        assertThrows(IllegalArgumentException.class,
                () -> service.saveConsent(patientId, clinicId, command("Ana", " "), userId));

        verify(consentRepository, never()).save(any());
    }

    @Test
    void saveCreatesConsentWithDocumentAndSignatureHashes() throws Exception {
        givenAccess(AccessLevel.READ_WRITE);
        when(consentRepository.findByPatientIdAndClinicId(patientId, clinicId)).thenReturn(Optional.empty());
        when(consentRepository.save(any(PrivacyConsent.class))).thenAnswer(inv -> inv.getArgument(0));

        PrivacyConsent saved = service.saveConsent(patientId, clinicId, command("  Ana Perez ", "data:image/png;base64,AAA"), userId);

        assertNotNull(saved.getId());
        assertEquals(patientId, saved.getPatientId());
        assertEquals(clinicId, saved.getClinicId());
        assertEquals("Ana Perez", saved.getSignerName());
        assertEquals("Aviso de privacidad v1", saved.getPrivacyNoticeText());
        assertEquals(sha256("Aviso de privacidad v1"), saved.getDocumentHash());
        assertEquals(sha256("data:image/png;base64,AAA"), saved.getSignatureImageHash());
        assertEquals("10.0.0.1", saved.getIpAddress());
        assertEquals("JUnit", saved.getUserAgent());
        assertNotNull(saved.getSignedAt());
    }

    @Test
    void saveReusesExistingConsentRecordAndRefreshesSignature() {
        givenAccess(AccessLevel.READ_WRITE);
        UUID existingId = UUID.randomUUID();
        LocalDateTime created = LocalDateTime.of(2026, 1, 1, 9, 0);
        PrivacyConsent existing = PrivacyConsent.builder().id(existingId).createdAt(created)
                .signerName("Anterior").signedAt(created).build();
        when(consentRepository.findByPatientIdAndClinicId(patientId, clinicId)).thenReturn(Optional.of(existing));
        when(consentRepository.save(existing)).thenReturn(existing);

        PrivacyConsent saved = service.saveConsent(patientId, clinicId, command("Ana", "firma-nueva"), userId);

        assertSame(existing, saved);
        assertEquals(existingId, saved.getId());
        assertEquals(created, saved.getCreatedAt());
        assertEquals("Ana", saved.getSignerName());
        assertTrue(saved.getSignedAt().isAfter(created));
    }

    @Test
    void sameNoticeTextAlwaysProducesTheSameDocumentHash() {
        givenAccess(AccessLevel.READ_WRITE);
        when(consentRepository.findByPatientIdAndClinicId(patientId, clinicId)).thenReturn(Optional.empty());
        when(consentRepository.save(any(PrivacyConsent.class))).thenAnswer(inv -> inv.getArgument(0));

        PrivacyConsent first = service.saveConsent(patientId, clinicId, command("Ana", "firma-1"), userId);
        PrivacyConsent second = service.saveConsent(patientId, clinicId, command("Ana", "firma-2"), userId);

        assertEquals(first.getDocumentHash(), second.getDocumentHash());
        assertTrue(!first.getSignatureImageHash().equals(second.getSignatureImageHash()));
    }

    @Test
    void saveUsesEmptyHashWhenNoticeTextIsMissing() {
        givenAccess(AccessLevel.READ_WRITE);
        when(consentRepository.findByPatientIdAndClinicId(patientId, clinicId)).thenReturn(Optional.empty());
        when(consentRepository.save(any(PrivacyConsent.class))).thenAnswer(inv -> inv.getArgument(0));

        PrivacyConsent saved = service.saveConsent(patientId, clinicId,
                new SignConsentCommand(null, "Ana", "firma", null, null), userId);

        assertEquals("", saved.getDocumentHash());
    }

    @Test
    void getConsentRejectsUsersWithoutAccess() {
        givenAccess(AccessLevel.NONE);

        assertThrows(ClinicAccessDeniedException.class, () -> service.getConsent(patientId, clinicId, userId));

        verify(consentRepository, never()).findByPatientIdAndClinicId(any(), any());
    }

    @Test
    void getConsentReturnsStoredConsentForReadOnlyAccess() {
        givenAccess(AccessLevel.READ_ONLY);
        PrivacyConsent consent = PrivacyConsent.builder().id(UUID.randomUUID()).build();
        when(consentRepository.findByPatientIdAndClinicId(patientId, clinicId)).thenReturn(Optional.of(consent));

        assertEquals(Optional.of(consent), service.getConsent(patientId, clinicId, userId));
    }
}
