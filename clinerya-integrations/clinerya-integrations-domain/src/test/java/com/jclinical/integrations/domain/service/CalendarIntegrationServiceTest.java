package com.jclinical.integrations.domain.service;

import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.core.security.StaffPermission;
import com.jclinical.core.security.StaffPermissionCheckerPort;
import com.jclinical.integrations.domain.model.CalendarCredentials;
import com.jclinical.integrations.domain.ports.in.ManageCalendarIntegrationUseCase.CalendarConnectionStatus;
import com.jclinical.integrations.domain.ports.out.CalendarCredentialsRepositoryPort;
import com.jclinical.integrations.domain.ports.out.GoogleOAuthPort;
import com.jclinical.integrations.domain.ports.out.GoogleOAuthPort.GoogleTokenResponse;
import com.jclinical.integrations.domain.ports.out.StateCodecPort;
import com.jclinical.integrations.domain.ports.out.StateCodecPort.DecodedState;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CalendarIntegrationServiceTest {

    @Mock private CalendarCredentialsRepositoryPort credentialsRepository;
    @Mock private GoogleOAuthPort oAuthPort;
    @Mock private StateCodecPort stateCodec;
    @Mock private StaffPermissionCheckerPort permissionChecker;

    private CalendarIntegrationService service;

    private final UUID clinicId = UUID.randomUUID();
    private final UUID staffId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = new CalendarIntegrationService(credentialsRepository, oAuthPort, stateCodec, permissionChecker);
    }

    private void allow() {
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.MANAGE_INTEGRATIONS)).thenReturn(true);
    }

    // ---------- autorizacion ----------

    @Test
    void permissionProtectedOperationsRejectUnauthenticatedUser() {
        assertThrows(ClinicAccessDeniedException.class,
                () -> service.getAuthorizationUrl(clinicId, null, staffId, false));
        assertThrows(ClinicAccessDeniedException.class, () -> service.disconnect(clinicId, null, staffId));
        assertThrows(ClinicAccessDeniedException.class, () -> service.getStatus(clinicId, null, staffId));
        assertThrows(ClinicAccessDeniedException.class, () -> service.updatePreferences(clinicId, null, staffId, true));

        verifyNoInteractions(permissionChecker, credentialsRepository, oAuthPort, stateCodec);
    }

    @Test
    void permissionProtectedOperationsRejectUserWithoutIntegrationsPermission() {
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.MANAGE_INTEGRATIONS)).thenReturn(false);

        assertThrows(ClinicAccessDeniedException.class,
                () -> service.getAuthorizationUrl(clinicId, userId, staffId, false));
        assertThrows(ClinicAccessDeniedException.class, () -> service.disconnect(clinicId, userId, staffId));
        assertThrows(ClinicAccessDeniedException.class, () -> service.getStatus(clinicId, userId, staffId));
        assertThrows(ClinicAccessDeniedException.class, () -> service.updatePreferences(clinicId, userId, staffId, true));

        verifyNoInteractions(credentialsRepository, oAuthPort, stateCodec);
    }

    // ---------- getAuthorizationUrl ----------

    @Test
    void authorizationUrlCarriesEncodedStateOfClinicAndStaff() {
        allow();
        when(stateCodec.encode(clinicId, staffId, true)).thenReturn("estado-firmado");
        when(oAuthPort.buildAuthorizationUrl("estado-firmado")).thenReturn("https://accounts.google.test/auth?state=estado-firmado");

        assertEquals("https://accounts.google.test/auth?state=estado-firmado",
                service.getAuthorizationUrl(clinicId, userId, staffId, true));
    }

    // ---------- handleOAuthCallback ----------

    @Test
    void callbackCreatesCredentialsForFirstConnection() {
        LocalDateTime expiry = LocalDateTime.now().plusHours(1);
        when(stateCodec.decode("estado")).thenReturn(new DecodedState(clinicId, staffId, true));
        when(oAuthPort.exchangeAuthorizationCode("codigo")).thenReturn(new GoogleTokenResponse("acceso", "refresco", expiry));
        when(oAuthPort.fetchAccountEmail("acceso")).thenReturn("dr@gmail.test");
        when(credentialsRepository.findByClinicIdAndStaffId(clinicId, staffId)).thenReturn(Optional.empty());

        service.handleOAuthCallback("estado", "codigo");

        ArgumentCaptor<CalendarCredentials> captor = ArgumentCaptor.forClass(CalendarCredentials.class);
        verify(credentialsRepository).save(captor.capture());
        CalendarCredentials saved = captor.getValue();
        assertNotNull(saved.getId());
        assertEquals(clinicId, saved.getClinicId());
        assertEquals(staffId, saved.getStaffId());
        assertEquals("primary", saved.getGoogleCalendarId());
        assertEquals("dr@gmail.test", saved.getGoogleAccountEmail());
        assertEquals("acceso", saved.getAccessToken());
        assertEquals("refresco", saved.getRefreshToken());
        assertEquals(expiry, saved.getTokenExpiry());
        assertTrue(saved.isImportPastEvents());
        assertNotNull(saved.getCreatedAt());
    }

    @Test
    void callbackKeepsStoredRefreshTokenWhenGoogleDoesNotSendANewOne() {
        CalendarCredentials existing = CalendarCredentials.builder().id(UUID.randomUUID()).clinicId(clinicId)
                .staffId(staffId).refreshToken("refresco-previo").build();
        when(stateCodec.decode("estado")).thenReturn(new DecodedState(clinicId, staffId, false));
        when(oAuthPort.exchangeAuthorizationCode("codigo"))
                .thenReturn(new GoogleTokenResponse("acceso-nuevo", null, LocalDateTime.now().plusHours(1)));
        when(oAuthPort.fetchAccountEmail("acceso-nuevo")).thenReturn("dr@gmail.test");
        when(credentialsRepository.findByClinicIdAndStaffId(clinicId, staffId)).thenReturn(Optional.of(existing));

        service.handleOAuthCallback("estado", "codigo");

        assertEquals("refresco-previo", existing.getRefreshToken());
        assertEquals("acceso-nuevo", existing.getAccessToken());
        assertFalse(existing.isImportPastEvents());
        verify(credentialsRepository).save(existing);
    }

    @Test
    void callbackFailsWhenThereIsNoRefreshTokenAnywhere() {
        when(stateCodec.decode("estado")).thenReturn(new DecodedState(clinicId, staffId, false));
        when(oAuthPort.exchangeAuthorizationCode("codigo"))
                .thenReturn(new GoogleTokenResponse("acceso", null, LocalDateTime.now().plusHours(1)));
        when(oAuthPort.fetchAccountEmail("acceso")).thenReturn("dr@gmail.test");
        when(credentialsRepository.findByClinicIdAndStaffId(clinicId, staffId)).thenReturn(Optional.empty());

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> service.handleOAuthCallback("estado", "codigo"));

        assertTrue(ex.getMessage().contains("refresh_token"));
        verify(credentialsRepository, never()).save(any());
    }

    // ---------- disconnect ----------

    @Test
    void disconnectRevokesTokenAndDeletesCredentials() {
        allow();
        CalendarCredentials credentials = CalendarCredentials.builder().refreshToken("refresco").build();
        when(credentialsRepository.findByClinicIdAndStaffId(clinicId, staffId)).thenReturn(Optional.of(credentials));

        service.disconnect(clinicId, userId, staffId);

        verify(oAuthPort).revokeToken("refresco");
        verify(credentialsRepository).deleteByClinicIdAndStaffId(clinicId, staffId);
    }

    @Test
    void disconnectDoesNothingWhenThereIsNoConnection() {
        allow();
        when(credentialsRepository.findByClinicIdAndStaffId(clinicId, staffId)).thenReturn(Optional.empty());

        service.disconnect(clinicId, userId, staffId);

        verifyNoInteractions(oAuthPort);
        verify(credentialsRepository, never()).deleteByClinicIdAndStaffId(any(), any());
    }

    // ---------- getStatus ----------

    @Test
    void statusReportsConnectedAccountAndPreference() {
        allow();
        when(credentialsRepository.findByClinicIdAndStaffId(clinicId, staffId)).thenReturn(Optional.of(
                CalendarCredentials.builder().googleAccountEmail("dr@gmail.test").importPastEvents(true).build()));

        CalendarConnectionStatus status = service.getStatus(clinicId, userId, staffId);

        assertTrue(status.connected());
        assertEquals("dr@gmail.test", status.email());
        assertTrue(status.importPastEvents());
    }

    @Test
    void statusReportsDisconnectedWhenNoCredentialsExist() {
        allow();
        when(credentialsRepository.findByClinicIdAndStaffId(clinicId, staffId)).thenReturn(Optional.empty());

        CalendarConnectionStatus status = service.getStatus(clinicId, userId, staffId);

        assertFalse(status.connected());
        assertNull(status.email());
        assertFalse(status.importPastEvents());
    }

    // ---------- updatePreferences ----------

    @Test
    void changingPreferenceResetsSyncTokenToForceFullSync() {
        allow();
        CalendarCredentials credentials = CalendarCredentials.builder().importPastEvents(false)
                .calendarSyncToken("token-incremental").build();
        when(credentialsRepository.findByClinicIdAndStaffId(clinicId, staffId)).thenReturn(Optional.of(credentials));

        service.updatePreferences(clinicId, userId, staffId, true);

        assertTrue(credentials.isImportPastEvents());
        assertNull(credentials.getCalendarSyncToken());
        verify(credentialsRepository).save(credentials);
    }

    @Test
    void unchangedPreferenceDoesNotTouchCredentials() {
        allow();
        CalendarCredentials credentials = CalendarCredentials.builder().importPastEvents(true)
                .calendarSyncToken("token-incremental").build();
        when(credentialsRepository.findByClinicIdAndStaffId(clinicId, staffId)).thenReturn(Optional.of(credentials));

        service.updatePreferences(clinicId, userId, staffId, true);

        assertEquals("token-incremental", credentials.getCalendarSyncToken());
        verify(credentialsRepository, never()).save(any());
    }

    @Test
    void updatingPreferenceWithoutConnectionDoesNothing() {
        allow();
        when(credentialsRepository.findByClinicIdAndStaffId(clinicId, staffId)).thenReturn(Optional.empty());

        service.updatePreferences(clinicId, userId, staffId, true);

        verify(credentialsRepository, never()).save(any());
    }

    // ---------- modelo ----------

    @Test
    void accessTokenIsConsideredExpiringWithinTwoMinutesOrWithoutExpiry() {
        assertTrue(CalendarCredentials.builder().build().isAccessTokenExpiringSoon());
        assertTrue(CalendarCredentials.builder().tokenExpiry(LocalDateTime.now().plusSeconds(60)).build()
                .isAccessTokenExpiringSoon());
        assertFalse(CalendarCredentials.builder().tokenExpiry(LocalDateTime.now().plusMinutes(30)).build()
                .isAccessTokenExpiringSoon());
    }

    @Test
    void updateAccessTokenReplacesTokenAndExpiry() {
        CalendarCredentials credentials = new CalendarCredentials();
        LocalDateTime expiry = LocalDateTime.now().plusHours(1);

        credentials.updateAccessToken("nuevo", expiry);

        assertEquals("nuevo", credentials.getAccessToken());
        assertEquals(expiry, credentials.getTokenExpiry());
        assertNotNull(credentials.getUpdatedAt());
    }
}
