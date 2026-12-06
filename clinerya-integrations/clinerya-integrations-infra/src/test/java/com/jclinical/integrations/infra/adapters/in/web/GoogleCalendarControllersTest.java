package com.jclinical.integrations.infra.adapters.in.web;

import com.jclinical.integrations.domain.ports.in.ManageCalendarIntegrationUseCase;
import com.jclinical.integrations.infra.adapters.in.web.dto.CalendarPreferencesRequest;
import com.jclinical.users.infra.security.CurrentUserResolver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GoogleCalendarControllersTest {

    @Mock ManageCalendarIntegrationUseCase integrationUseCase;
    @Mock CurrentUserResolver currentUserResolver;

    @Test
    void authenticatedControllerDelegatesConnectionPreferencesStatusAndDisconnect() {
        GoogleCalendarController controller = new GoogleCalendarController(integrationUseCase, currentUserResolver);
        UUID clinicId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        when(currentUserResolver.getCurrentUserId()).thenReturn(userId);
        when(integrationUseCase.getAuthorizationUrl(clinicId, userId, staffId, true)).thenReturn("https://accounts.example/auth");
        when(integrationUseCase.getStatus(clinicId, userId, staffId))
                .thenReturn(new ManageCalendarIntegrationUseCase.CalendarConnectionStatus(true, "cal@example.test", true));

        assertEquals("https://accounts.example/auth", controller.connect(clinicId, staffId, true).getBody().authorizationUrl());
        var status = controller.status(clinicId, staffId).getBody();
        assertEquals(true, status.connected());
        assertEquals("cal@example.test", status.email());
        assertEquals(true, status.importPastEvents());
        assertEquals(HttpStatus.OK, controller.updatePreferences(clinicId, staffId,
                new CalendarPreferencesRequest(false)).getStatusCode());
        assertEquals(HttpStatus.NO_CONTENT, controller.disconnect(clinicId, staffId).getStatusCode());
        verify(integrationUseCase).updatePreferences(clinicId, userId, staffId, false);
        verify(integrationUseCase).disconnect(clinicId, userId, staffId);
    }

    @Test
    void callbackRedirectsConnectedOnlyAfterSuccessfulExchange() {
        GoogleCalendarCallbackController callback = new GoogleCalendarCallbackController(integrationUseCase);
        ReflectionTestUtils.setField(callback, "frontendBaseUrl", "http://localhost:5173");
        var connected = callback.callback("oauth-code", "signed-state", null);
        assertEquals(HttpStatus.FOUND, connected.getStatusCode());
        assertEquals("http://localhost:5173?googleCalendar=connected", connected.getHeaders().getFirst(HttpHeaders.LOCATION));
        verify(integrationUseCase).handleOAuthCallback("signed-state", "oauth-code");

        var providerError = callback.callback(null, null, "access_denied");
        assertEquals("http://localhost:5173?googleCalendar=error", providerError.getHeaders().getFirst(HttpHeaders.LOCATION));
        var incomplete = callback.callback("code", null, null);
        assertEquals("http://localhost:5173?googleCalendar=error", incomplete.getHeaders().getFirst(HttpHeaders.LOCATION));
        doThrow(new IllegalStateException("invalid state")).when(integrationUseCase).handleOAuthCallback("bad", "code");
        var invalid = callback.callback("code", "bad", null);
        assertEquals("http://localhost:5173?googleCalendar=error", invalid.getHeaders().getFirst(HttpHeaders.LOCATION));
    }
}
