package com.jclinical.auth.infra.adapters.out;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class JwtTokenProviderRefreshTest {

    private static final String SECRET = "secreto-de-prueba-muy-largo-para-firmar-tokens-jwt-clinerya";
    private static final Instant NOW = Instant.parse("2026-12-11T18:00:00Z");
    private static final UUID USER_ID = UUID.fromString("17fda4ea-935f-4ea8-bccc-568b68727409");
    private static final UUID FAMILY_ID = UUID.fromString("19e8c4ea-46c5-48ca-b57c-d53d2a3a6e3e");

    @Test
    void refreshTokensHaveUniqueJtisEvenWhenCreatedAtTheSameInstant() {
        JwtTokenProvider provider = provider();

        String first = provider.createRefreshToken(USER_ID, "doctora@example.com");
        String second = provider.createRefreshToken(USER_ID, "doctora@example.com");

        assertNotEquals(first, second);
        assertNotNull(provider.getTokenIdFromToken(first));
        assertNotEquals(provider.getTokenIdFromToken(first), provider.getTokenIdFromToken(second));
        assertNotNull(provider.getRefreshFamilyId(first));
    }

    @Test
    void rotationKeepsTheFamilyAndAssignsANewJti() {
        JwtTokenProvider provider = provider();
        String previous = provider.createRefreshToken(USER_ID, "doctora@example.com", FAMILY_ID);
        String rotated = provider.createRefreshToken(USER_ID, "doctora@example.com", FAMILY_ID);

        assertEquals(FAMILY_ID, provider.getRefreshFamilyId(previous));
        assertEquals(FAMILY_ID, provider.getRefreshFamilyId(rotated));
        assertNotEquals(provider.getTokenIdFromToken(previous), provider.getTokenIdFromToken(rotated));
    }

    @Test
    void familyAndTokenIdsCanBeReadFromCurrentAndLegacyRefreshTokens() {
        JwtTokenProvider provider = provider();
        String current = provider.createRefreshToken(USER_ID, "doctora@example.com", FAMILY_ID);
        String legacy = Jwts.builder()
                .subject(USER_ID.toString())
                .claim("email", "doctora@example.com")
                .claim("type", "REFRESH")
                .issuedAt(Date.from(NOW))
                .expiration(Date.from(NOW.plusSeconds(60)))
                .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)))
                .compact();

        assertEquals(FAMILY_ID, provider.getRefreshFamilyId(current));
        assertNotNull(provider.getTokenIdFromToken(current));
        assertNull(provider.getRefreshFamilyId(legacy));
        assertNull(provider.getTokenIdFromToken(legacy));
    }

    private JwtTokenProvider provider() {
        return new JwtTokenProvider(SECRET, 1_800_000L, 604_800_000L,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }
}
