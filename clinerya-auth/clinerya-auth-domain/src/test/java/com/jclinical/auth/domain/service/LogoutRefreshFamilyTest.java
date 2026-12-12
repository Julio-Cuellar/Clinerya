package com.jclinical.auth.domain.service;

import com.jclinical.auth.domain.ports.out.TokenProviderPort;
import com.jclinical.auth.domain.ports.out.TokenRepositoryPort;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LogoutRefreshFamilyTest {

    @Test
    void logoutOfARefreshAlsoRevokesItsFamily() {
        UUID familyId = UUID.fromString("1aec26de-8d53-4320-8e96-5418efdb376a");
        RecordingRepository repository = new RecordingRepository();
        TestTokenProvider provider = new TestTokenProvider(familyId);

        new LogoutService(repository, provider).logout("refresh-token");

        assertEquals("refresh-token", repository.blacklistedToken);
        assertEquals(100_000L, repository.blacklistLifetime);
        assertEquals(familyId, repository.revokedFamily);
        assertEquals(604_800_000L, repository.familyLifetime);
    }

    private static final class RecordingRepository implements TokenRepositoryPort {
        private String blacklistedToken;
        private long blacklistLifetime;
        private UUID revokedFamily;
        private long familyLifetime;

        @Override public void blacklistToken(String token, long expirationTimeMs) {
            blacklistedToken = token;
            blacklistLifetime = expirationTimeMs;
        }
        @Override public boolean isBlacklisted(String token) { return false; }
        @Override public boolean markUsed(String token, long expirationTimeMs) { return true; }
        @Override public Instant usedAt(String token) { return null; }
        @Override public boolean isRefreshFamilyRevoked(UUID familyId) { return false; }
        @Override public void revokeRefreshFamily(UUID familyId, long expirationTimeMs) {
            revokedFamily = familyId;
            familyLifetime = expirationTimeMs;
        }
    }

    private record TestTokenProvider(UUID familyId) implements TokenProviderPort {
        @Override public String createToken(UUID userId, String email) { return "access"; }
        @Override public String createRefreshToken(UUID userId, String email) { return "refresh"; }
        @Override public String createRefreshToken(UUID userId, String email, UUID family) { return "refresh"; }
        @Override public boolean validateAccessToken(String token) { return false; }
        @Override public boolean validateRefreshToken(String token) { return true; }
        @Override public String getUserIdFromToken(String token) { return ""; }
        @Override public String getEmailFromToken(String token) { return ""; }
        @Override public long millisUntilExpiry(String token) { return 100_000L; }
        @Override public UUID getRefreshFamilyId(String token) { return familyId; }
        @Override public UUID getTokenIdFromToken(String token) { return UUID.randomUUID(); }
        @Override public long refreshTokenLifetimeMillis() { return 604_800_000L; }
    }
}
