package com.jclinical.integrations.infra.service;

import com.jclinical.integrations.domain.model.CalendarCredentials;
import com.jclinical.integrations.domain.ports.out.CalendarCredentialsRepositoryPort;
import com.jclinical.integrations.domain.ports.out.GoogleOAuthPort;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CredentialsTokenRefresherTest {

    @Mock CalendarCredentialsRepositoryPort repository;
    @Mock GoogleOAuthPort oauth;

    @Test
    void returnsCredentialsUnchangedWhenTokenIsNotNearExpiry() {
        CredentialsTokenRefresher refresher = new CredentialsTokenRefresher(repository, oauth);
        CalendarCredentials credentials = CalendarCredentials.builder().accessToken("current")
                .refreshToken("refresh").tokenExpiry(LocalDateTime.now().plusHours(1)).build();

        assertSame(credentials, refresher.ensureFreshToken(credentials));

        verify(oauth, never()).refreshAccessToken(org.mockito.ArgumentMatchers.anyString());
        verify(repository, never()).save(credentials);
    }

    @Test
    void refreshesAndPersistsCredentialsWhenTokenIsExpiringSoon() {
        CredentialsTokenRefresher refresher = new CredentialsTokenRefresher(repository, oauth);
        CalendarCredentials credentials = CalendarCredentials.builder().accessToken("old")
                .refreshToken("refresh").tokenExpiry(LocalDateTime.now().minusMinutes(1)).build();
        LocalDateTime expiry = LocalDateTime.now().plusHours(1);
        when(oauth.refreshAccessToken("refresh")).thenReturn(new GoogleOAuthPort.GoogleTokenResponse("new", null, expiry));
        when(repository.save(credentials)).thenReturn(credentials);

        CalendarCredentials refreshed = refresher.ensureFreshToken(credentials);

        assertSame(credentials, refreshed);
        assertEquals("new", refreshed.getAccessToken());
        assertEquals(expiry, refreshed.getTokenExpiry());
        verify(repository).save(credentials);
    }
}
