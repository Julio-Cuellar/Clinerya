package com.jclinical.auth.domain.service;

import com.jclinical.auth.domain.model.RefreshTokenResult;
import com.jclinical.auth.domain.ports.out.TokenProviderPort;
import com.jclinical.auth.domain.ports.out.TokenRepositoryPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RefreshTokenRotationTest {

    private static final String REFRESH = "refresh-original";
    private static final UUID USER_ID = UUID.fromString("b57f1c32-b4ea-4761-8a94-105ec7214a20");
    private static final UUID FAMILY_ID = UUID.fromString("94e3a8c3-7c66-4e89-9804-02c58e6b62ad");
    private static final Instant NOW = Instant.parse("2026-12-11T18:00:00Z");
    private static final long REFRESH_TTL_MS = 604_800_000L;
    private static final String INVALID_MESSAGE = "Refresh token inválido o expirado";

    private final FakeTokenProvider tokenProvider = new FakeTokenProvider();
    private final FakeTokenRepository tokenRepository = new FakeTokenRepository();
    private RefreshTokenService service;

    @BeforeEach
    void setUp() {
        service = new RefreshTokenService(tokenProvider, tokenRepository,
                Clock.fixed(NOW, ZoneOffset.UTC));
        tokenProvider.registerRefresh(REFRESH, FAMILY_ID, UUID.fromString("ce8fe449-e1ab-493e-97d3-cd837b164b58"));
    }

    @Test
    void firstUseRotatesRefreshKeepingFamilyAndIssuingANewJti() {
        RefreshTokenResult result = service.refresh(REFRESH);

        assertEquals("access-1", result.accessToken());
        assertEquals("refresh-1", result.refreshToken());
        assertEquals(FAMILY_ID, tokenProvider.getRefreshFamilyId(result.refreshToken()));
        assertNotEquals(tokenProvider.getTokenIdFromToken(REFRESH),
                tokenProvider.getTokenIdFromToken(result.refreshToken()));
        assertEquals(FAMILY_ID, tokenProvider.lastCreatedFamilyId);
        assertTrue(tokenRepository.usedTokens.contains(REFRESH));
    }

    @Test
    void aSecondUseInsideTheTenSecondWindowGetsOnlyANewAccessToken() {
        tokenRepository.usedTokens.add(REFRESH);
        tokenRepository.usedAt.put(REFRESH, NOW.minusSeconds(10));

        RefreshTokenResult result = service.refresh(REFRESH);

        assertEquals("access-1", result.accessToken());
        assertNull(result.refreshToken());
        assertEquals(0, tokenProvider.refreshTokensCreated);
        assertTrue(tokenRepository.revokedFamilies.isEmpty());
    }

    @Test
    void aSecondUseAfterTheGraceWindowRevokesTheFamilyAndRejectsTheToken() {
        tokenRepository.usedTokens.add(REFRESH);
        tokenRepository.usedAt.put(REFRESH, NOW.minusMillis(10_001));

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> service.refresh(REFRESH));

        assertEquals(INVALID_MESSAGE, error.getMessage());
        assertTrue(tokenRepository.revokedFamilies.contains(FAMILY_ID));
    }

    @Test
    void aPreviouslyRevokedFamilyIsRejectedBeforeUsingTheToken() {
        tokenRepository.revokedFamilies.add(FAMILY_ID);

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> service.refresh(REFRESH));

        assertEquals(INVALID_MESSAGE, error.getMessage());
        assertFalse(tokenRepository.usedTokens.contains(REFRESH));
    }

    @Test
    void aLegacyRefreshGetsANewFamilyOnceAndReuseIsRejectedWithoutGrace() {
        tokenProvider.registerRefresh(REFRESH, null,
                UUID.fromString("ce8fe449-e1ab-493e-97d3-cd837b164b58"));

        RefreshTokenResult rotated = service.refresh(REFRESH);

        assertEquals("refresh-1", rotated.refreshToken());
        assertNotNull(tokenProvider.getRefreshFamilyId(rotated.refreshToken()));
        tokenRepository.usedAt.put(REFRESH, NOW.minusSeconds(1));
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> service.refresh(REFRESH));

        assertEquals(INVALID_MESSAGE, error.getMessage());
        assertTrue(tokenRepository.revokedFamilies.isEmpty());
    }

    @Test
    void aLostAtomicRaceInsideGraceReturnsOnlyAccessAndOutsideGraceRevokes() {
        tokenRepository.usedTokens.add(REFRESH);
        tokenRepository.usedAt.put(REFRESH, NOW.minusSeconds(9));

        RefreshTokenResult graceResult = service.refresh(REFRESH);

        assertNull(graceResult.refreshToken());
        assertTrue(tokenRepository.revokedFamilies.isEmpty());

        tokenRepository.usedAt.put(REFRESH, NOW.minusSeconds(11));
        assertThrows(IllegalArgumentException.class, () -> service.refresh(REFRESH));
        assertTrue(tokenRepository.revokedFamilies.contains(FAMILY_ID));
    }

    @Test
    void accessTokenCannotBeUsedAsRefresh() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> service.refresh("access-token"));

        assertEquals(INVALID_MESSAGE, error.getMessage());
    }

    private static final class FakeTokenProvider implements TokenProviderPort {
        private final Map<String, UUID> families = new HashMap<>();
        private final Map<String, UUID> tokenIds = new HashMap<>();
        private int accessTokensCreated;
        private int refreshTokensCreated;
        private UUID lastCreatedFamilyId;

        void registerRefresh(String token, UUID familyId, UUID jti) {
            families.put(token, familyId);
            tokenIds.put(token, jti);
        }

        @Override
        public String createToken(UUID userId, String email) {
            return "access-" + ++accessTokensCreated;
        }

        @Override
        public String createRefreshToken(UUID userId, String email) {
            return createRefreshToken(userId, email, UUID.randomUUID());
        }

        @Override
        public String createRefreshToken(UUID userId, String email, UUID familyId) {
            String token = "refresh-" + ++refreshTokensCreated;
            lastCreatedFamilyId = familyId;
            registerRefresh(token, familyId, UUID.randomUUID());
            return token;
        }

        @Override public boolean validateAccessToken(String token) { return token.startsWith("access-"); }
        @Override public boolean validateRefreshToken(String token) { return families.containsKey(token); }
        @Override public String getUserIdFromToken(String token) { return USER_ID.toString(); }
        @Override public String getEmailFromToken(String token) { return "doctora@example.com"; }
        @Override public long millisUntilExpiry(String token) { return REFRESH_TTL_MS; }
        @Override public UUID getRefreshFamilyId(String token) { return families.get(token); }
        @Override public UUID getTokenIdFromToken(String token) { return tokenIds.get(token); }
        @Override public long refreshTokenLifetimeMillis() { return REFRESH_TTL_MS; }
    }

    private static final class FakeTokenRepository implements TokenRepositoryPort {
        private final Set<String> usedTokens = new HashSet<>();
        private final Map<String, Instant> usedAt = new HashMap<>();
        private final Set<UUID> revokedFamilies = new HashSet<>();

        @Override public void blacklistToken(String token, long expirationTimeMs) { usedTokens.add(token); }
        @Override public boolean isBlacklisted(String token) { return usedTokens.contains(token); }

        @Override
        public boolean markUsed(String token, long expirationTimeMs) {
            if (!usedTokens.add(token)) {
                return false;
            }
            usedAt.put(token, NOW);
            return true;
        }

        @Override public Instant usedAt(String token) { return usedAt.get(token); }
        @Override public boolean isRefreshFamilyRevoked(UUID familyId) { return revokedFamilies.contains(familyId); }
        @Override public void revokeRefreshFamily(UUID familyId, long expirationTimeMs) { revokedFamilies.add(familyId); }
    }
}
