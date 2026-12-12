package com.jclinical.auth.domain.service;

import com.jclinical.auth.domain.ports.in.LogoutUseCase;
import com.jclinical.auth.domain.ports.out.TokenProviderPort;
import com.jclinical.auth.domain.ports.out.TokenRepositoryPort;
import java.util.UUID;

/**
 * Revoca los tokens de acceso y refresco al cerrar la sesión.
 */
public class LogoutService implements LogoutUseCase {
    private final TokenRepositoryPort tokenRepository;
    private final TokenProviderPort tokenProvider;

    /**
     * Crea el servicio con sus puertos de token.
     *
     * @param tokenRepository persistencia de revocaciones
     * @param tokenProvider lector y validador de tokens
     */
    public LogoutService(TokenRepositoryPort tokenRepository, TokenProviderPort tokenProvider) {
        this.tokenRepository = tokenRepository;
        this.tokenProvider = tokenProvider;
    }

    /**
     * Revoca el token y, si es un refresh con familia, invalida también la familia.
     *
     * @param token bearer o refresh token presentado; los valores nulos o vacíos se ignoran
     */
    @Override
    public void logout(String token) {
        if (token == null || token.trim().isEmpty()) {
            return;
        }
        // La retención se deriva del propio token: un plazo fijo de 24 h dejaba revivir
        // los refresh (7 días de vida) una vez vencida la entrada en la blacklist.
        long remaining = tokenProvider.millisUntilExpiry(token);
        if (remaining <= 0L) {
            return;
        }
        tokenRepository.blacklistToken(token, remaining);
        if (tokenProvider.validateRefreshToken(token)) {
            UUID familyId = tokenProvider.getRefreshFamilyId(token);
            if (familyId != null) {
                tokenRepository.revokeRefreshFamily(familyId,
                        tokenProvider.refreshTokenLifetimeMillis());
            }
        }
    }
}
