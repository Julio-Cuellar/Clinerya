package com.jclinical.auth.infra.adapters.in.web;

import com.jclinical.auth.domain.ports.in.LoginUseCase;
import com.jclinical.auth.domain.ports.in.LogoutUseCase;
import com.jclinical.auth.domain.ports.in.RefreshTokenUseCase;
import com.jclinical.auth.domain.model.RefreshTokenResult;
import com.jclinical.auth.infra.adapters.in.web.dto.LoginRequest;
import com.jclinical.auth.infra.adapters.in.web.dto.LoginResponse;
import com.jclinical.auth.infra.adapters.in.web.dto.TokenRefreshResponse;
import com.jclinical.auth.infra.adapters.out.JwtTokenProvider;
import com.jclinical.core.security.TooManyLoginAttemptsException;
import com.jclinical.users.domain.model.Theme;
import com.jclinical.users.domain.model.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * El refresh token ya no viaja en el cuerpo JSON: se entrega/lee/borra como cookie
 * HttpOnly (ver AuthController). Estas pruebas fijan ese contrato sin levantar Spring.
 */
@ExtendWith(MockitoExtension.class)
class AuthControllerTest {

    private static final long REFRESH_TTL_MS = 604_800_000L;
    private static final String JWT_SECRET = "secreto-de-prueba-muy-largo-para-firmar-tokens-jwt-clinerya";

    @Mock private LoginUseCase loginUseCase;
    @Mock private LogoutUseCase logoutUseCase;
    @Mock private RefreshTokenUseCase refreshTokenUseCase;
    @Mock private JwtTokenProvider jwtTokenProvider;

    private AuthController controller;

    @BeforeEach
    void setUp() {
        controller = new AuthController(loginUseCase, logoutUseCase, refreshTokenUseCase, jwtTokenProvider,
                REFRESH_TTL_MS, true);
    }

    private User user() {
        return User.builder()
                .id(UUID.randomUUID()).email("doc@example.com").fullName("Dra. Ejemplo")
                .themePreference(Theme.LIGHT).active(true).emailVerified(true)
                .build();
    }

    @Test
    void loginSetsRefreshTokenAsHttpOnlyCookieAndOmitsItFromTheBody() {
        User user = user();
        when(loginUseCase.login("doc@example.com", "secret")).thenReturn(user);
        when(jwtTokenProvider.createToken(user.getId(), user.getEmail())).thenReturn("access-token");
        when(jwtTokenProvider.createRefreshToken(user.getId(), user.getEmail())).thenReturn("refresh-token");
        MockHttpServletResponse httpResponse = new MockHttpServletResponse();

        ResponseEntity<LoginResponse> response = controller.login(
                new LoginRequest("doc@example.com", "secret"), httpResponse);

        assertThat(response.getBody().token()).isEqualTo("access-token");
        verify(jwtTokenProvider).createRefreshToken(user.getId(), user.getEmail());

        String setCookie = httpResponse.getHeader("Set-Cookie");
        assertThat(setCookie).contains("refresh_token=refresh-token");
        assertThat(setCookie).containsIgnoringCase("HttpOnly");
        assertThat(setCookie).containsIgnoringCase("Secure");
        assertThat(setCookie).contains("SameSite=Strict");
        assertThat(setCookie).contains("Path=/api/v1/auth");
        assertThat(setCookie).contains("Max-Age=" + (REFRESH_TTL_MS / 1000));
    }

    // CLINYA-97: el límite por cuenta se propaga tal cual (la traduce a 429 el manejador global)
    // y no se emite ningún token ni cookie.
    @Test
    void loginPropagatesTheTooManyAttemptsErrorWithoutIssuingTokensOrCookies() {
        when(loginUseCase.login("doc@example.com", "secret")).thenThrow(new TooManyLoginAttemptsException());
        MockHttpServletResponse httpResponse = new MockHttpServletResponse();

        assertThatThrownBy(() -> controller.login(new LoginRequest("doc@example.com", "secret"), httpResponse))
                .isInstanceOf(TooManyLoginAttemptsException.class)
                .hasMessage("Demasiados intentos. Intenta de nuevo en unos minutos.");

        assertThat(httpResponse.getHeader("Set-Cookie")).isNull();
        verifyNoInteractions(jwtTokenProvider);
    }

    @Test
    void refreshReadsTheTokenFromTheCookieParameterNotFromABody() {
        when(refreshTokenUseCase.refresh("refresh-token"))
                .thenReturn(new RefreshTokenResult("new-access-token", "rotated-refresh-token"));
        MockHttpServletResponse httpResponse = new MockHttpServletResponse();

        ResponseEntity<TokenRefreshResponse> response = controller.refresh("refresh-token", httpResponse);

        assertThat(response.getBody().token()).isEqualTo("new-access-token");
        assertThat(response.getBody().tokenType()).isEqualTo("Bearer");
        assertRefreshCookieAttributes(httpResponse.getHeader("Set-Cookie"), "rotated-refresh-token");
        verify(refreshTokenUseCase).refresh("refresh-token");
    }

    @Test
    void loginSetsARefreshCookieWhoseTokenHasAFamilyClaim() {
        User user = user();
        when(loginUseCase.login("doc@example.com", "secret")).thenReturn(user);
        com.jclinical.auth.infra.adapters.out.JwtTokenProvider realProvider =
                new com.jclinical.auth.infra.adapters.out.JwtTokenProvider(
                        JWT_SECRET, 1_800_000L, REFRESH_TTL_MS);
        AuthController realProviderController = new AuthController(loginUseCase, logoutUseCase,
                refreshTokenUseCase, realProvider, REFRESH_TTL_MS, true);
        MockHttpServletResponse httpResponse = new MockHttpServletResponse();

        realProviderController.login(new LoginRequest("doc@example.com", "secret"), httpResponse);

        String cookieToken = cookieValue(httpResponse.getHeader("Set-Cookie"));
        assertThat(realProvider.getRefreshFamilyId(cookieToken)).isNotNull();
        assertThat(realProvider.getTokenIdFromToken(cookieToken)).isNotNull();
    }

    @Test
    void refreshDuringGraceDoesNotSetACookie() {
        when(refreshTokenUseCase.refresh("refresh-token"))
                .thenReturn(new RefreshTokenResult("new-access-token", null));
        MockHttpServletResponse httpResponse = new MockHttpServletResponse();

        ResponseEntity<TokenRefreshResponse> response = controller.refresh("refresh-token", httpResponse);

        assertThat(response.getBody().token()).isEqualTo("new-access-token");
        assertThat(response.getBody().tokenType()).isEqualTo("Bearer");
        assertThat(httpResponse.getHeader("Set-Cookie")).isNull();
    }

    @Test
    void aLateRefreshReuseIsReturnedAsUnauthorized() {
        when(refreshTokenUseCase.refresh("refresh-token"))
                .thenThrow(new IllegalArgumentException("Refresh token inválido o expirado"));
        MockHttpServletResponse httpResponse = new MockHttpServletResponse();

        // Se responde 401 directamente: un ResponseStatusException lo convertiría en 500
        // el GlobalExceptionHandler genérico (verificado contra el backend real).
        ResponseEntity<TokenRefreshResponse> response = controller.refresh("refresh-token", httpResponse);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(response.getBody()).isNull();
        assertThat(httpResponse.getHeader("Set-Cookie")).isNull();
    }

    @Test
    void logoutBlacklistsBothTokensAndClearsTheCookie() {
        MockHttpServletResponse httpResponse = new MockHttpServletResponse();

        controller.logout("Bearer access-token", "refresh-token", httpResponse);

        verify(logoutUseCase).logout("access-token");
        verify(logoutUseCase).logout("refresh-token");

        String setCookie = httpResponse.getHeader("Set-Cookie");
        assertThat(setCookie).contains("refresh_token=");
        assertThat(setCookie).contains("Max-Age=0");
    }

    @Test
    void logoutToleratesAMissingRefreshCookie() {
        MockHttpServletResponse httpResponse = new MockHttpServletResponse();

        controller.logout("Bearer access-token", null, httpResponse);

        verify(logoutUseCase).logout("access-token");
        verify(logoutUseCase, org.mockito.Mockito.times(1)).logout(any());
    }

    private void assertRefreshCookieAttributes(String setCookie, String token) {
        assertThat(setCookie).contains("refresh_token=" + token);
        assertThat(setCookie).containsIgnoringCase("HttpOnly");
        assertThat(setCookie).containsIgnoringCase("Secure");
        assertThat(setCookie).contains("SameSite=Strict");
        assertThat(setCookie).contains("Path=/api/v1/auth");
        assertThat(setCookie).contains("Max-Age=" + (REFRESH_TTL_MS / 1000));
    }

    private String cookieValue(String setCookie) {
        return setCookie.substring("refresh_token=".length(), setCookie.indexOf(';'));
    }
}
