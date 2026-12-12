package com.jclinical.auth.domain.service;

import com.jclinical.auth.domain.ports.in.RefreshTokenUseCase;
import com.jclinical.auth.domain.model.RefreshTokenResult;
import com.jclinical.auth.domain.ports.out.TokenProviderPort;
import com.jclinical.auth.domain.ports.out.TokenRepositoryPort;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Valida, consume y rota refresh tokens; permite reintentos concurrentes breves.
 */
public class RefreshTokenService implements RefreshTokenUseCase {
    private static final Duration REUSE_GRACE = Duration.ofSeconds(10);

    private final TokenProviderPort tokenProvider;
    private final TokenRepositoryPort tokenRepository;
    private final Clock clock;

    /**
     * Crea el servicio usando el reloj UTC del sistema.
     *
     * @param tokenProvider emisor y lector de tokens
     * @param tokenRepository persistencia de uso y revocación
     */
    public RefreshTokenService(TokenProviderPort tokenProvider, TokenRepositoryPort tokenRepository) {
        this(tokenProvider, tokenRepository, Clock.systemUTC());
    }

    /**
     * Crea el servicio con un reloj inyectable para evaluar la ventana de gracia.
     *
     * @param tokenProvider emisor y lector de tokens
     * @param tokenRepository persistencia de uso y revocación
     * @param clock reloj UTC para la detección de reuso reciente
     */
    public RefreshTokenService(TokenProviderPort tokenProvider, TokenRepositoryPort tokenRepository, Clock clock) {
        this.tokenProvider = tokenProvider;
        this.tokenRepository = tokenRepository;
        this.clock = clock;
    }

    /**
     * Consume el token y emite credenciales rotadas o solo un access durante la gracia.
     *
     * @param refreshToken token de refresco presentado
     * @return resultado con access token y refresh nuevo si se rotó
     * @throws IllegalArgumentException si el token es inválido, la familia fue revocada o se detectó reuso tardío
     */
    @Override
    public RefreshTokenResult refresh(String refreshToken) {
        if (refreshToken == null || refreshToken.trim().isEmpty()) {
            throw new IllegalArgumentException("El refresh token es obligatorio");
        }
        if (!tokenProvider.validateRefreshToken(refreshToken)) {
            throw invalidRefreshToken();
        }

        UUID familyId = tokenProvider.getRefreshFamilyId(refreshToken);
        if (familyId != null && tokenRepository.isRefreshFamilyRevoked(familyId)) {
            throw invalidRefreshToken();
        }

        long remainingLifetime = tokenProvider.millisUntilExpiry(refreshToken);
        boolean firstUse = tokenRepository.markUsed(refreshToken, remainingLifetime);
        if (!firstUse) {
            Instant usedAt = tokenRepository.usedAt(refreshToken);
            if (familyId == null || !isWithinGrace(usedAt)
                    || tokenRepository.isRefreshFamilyRevoked(familyId)) {
                if (familyId != null) {
                    tokenRepository.revokeRefreshFamily(familyId,
                            tokenProvider.refreshTokenLifetimeMillis());
                }
                throw invalidRefreshToken();
            }

            String userId = tokenProvider.getUserIdFromToken(refreshToken);
            String email = tokenProvider.getEmailFromToken(refreshToken);
            return new RefreshTokenResult(tokenProvider.createToken(UUID.fromString(userId), email), null);
        }

        if (familyId != null && tokenRepository.isRefreshFamilyRevoked(familyId)) {
            throw invalidRefreshToken();
        }

        String userId = tokenProvider.getUserIdFromToken(refreshToken);
        String email = tokenProvider.getEmailFromToken(refreshToken);
        UUID nextFamilyId = familyId != null ? familyId : UUID.randomUUID();
        String accessToken = tokenProvider.createToken(UUID.fromString(userId), email);
        String nextRefreshToken = tokenProvider.createRefreshToken(UUID.fromString(userId), email, nextFamilyId);
        return new RefreshTokenResult(accessToken, nextRefreshToken);
    }

    private boolean isWithinGrace(Instant usedAt) {
        Instant now = clock.instant();
        if (usedAt == null || usedAt.isAfter(now)) {
            return false;
        }
        return !usedAt.isBefore(now.minus(REUSE_GRACE));
    }

    private IllegalArgumentException invalidRefreshToken() {
        return new IllegalArgumentException("Refresh token inválido o expirado");
    }
}
