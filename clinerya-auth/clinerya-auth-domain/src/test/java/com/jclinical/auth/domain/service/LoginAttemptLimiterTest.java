package com.jclinical.auth.domain.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CLINYA-97: contador en memoria de intentos fallidos por correo normalizado. */
class LoginAttemptLimiterTest {

    private static final Duration WINDOW = Duration.ofMinutes(15);

    private MutableClock clock;
    private LoginAttemptLimiter limiter;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2026-12-11T10:00:00Z"));
        limiter = new LoginAttemptLimiter(clock, 10, WINDOW, 100);
    }

    private void fail(String email, int times) {
        for (int i = 0; i < times; i++) {
            limiter.recordFailure(email);
        }
    }

    @Test
    void blocksOnlyAfterTheConfiguredNumberOfFailures() {
        fail("a@clinica.mx", 9);
        assertFalse(limiter.isBlocked("a@clinica.mx"));

        limiter.recordFailure("a@clinica.mx");

        assertTrue(limiter.isBlocked("a@clinica.mx"));
    }

    @Test
    void countsPerEmailIndependently() {
        fail("a@clinica.mx", 10);

        assertTrue(limiter.isBlocked("a@clinica.mx"));
        assertFalse(limiter.isBlocked("b@clinica.mx"));
    }

    @Test
    void normalizesCaseAndSurroundingSpaces() {
        fail("  Doctora@Clinica.MX ", 5);
        fail("doctora@clinica.mx", 5);

        assertTrue(limiter.isBlocked("DOCTORA@clinica.mx"));
        assertEquals(1, limiter.trackedKeys());
    }

    @Test
    void resetClearsTheCounter() {
        fail("a@clinica.mx", 10);

        limiter.reset(" A@Clinica.mx ");

        assertFalse(limiter.isBlocked("a@clinica.mx"));
        assertEquals(0, limiter.trackedKeys());
    }

    @Test
    void windowExpiresByItself() {
        fail("a@clinica.mx", 10);

        clock.advance(WINDOW.minusSeconds(1));
        assertTrue(limiter.isBlocked("a@clinica.mx"));

        clock.advance(Duration.ofSeconds(1));
        assertFalse(limiter.isBlocked("a@clinica.mx"));
    }

    @Test
    void anExpiredWindowStartsAFreshCountInsteadOfAccumulating() {
        fail("a@clinica.mx", 9);
        clock.advance(WINDOW.plusSeconds(1));

        limiter.recordFailure("a@clinica.mx");

        assertFalse(limiter.isBlocked("a@clinica.mx"));
    }

    @Test
    void blockedAttemptsDoNotExtendTheWindow() {
        fail("a@clinica.mx", 10);
        clock.advance(Duration.ofMinutes(10));
        fail("a@clinica.mx", 5);

        clock.advance(Duration.ofMinutes(5));

        assertFalse(limiter.isBlocked("a@clinica.mx"));
    }

    @Test
    void expiredEntriesAreEvictedSoMemoryDoesNotGrowWithoutBound() {
        for (int i = 0; i < 50; i++) {
            limiter.recordFailure("user" + i + "@clinica.mx");
        }
        assertEquals(50, limiter.trackedKeys());

        clock.advance(WINDOW.plusSeconds(1));
        limiter.recordFailure("nuevo@clinica.mx");

        assertEquals(1, limiter.trackedKeys());
    }

    @Test
    void neverTracksMoreKeysThanTheCapEvenWithoutExpiredEntries() {
        for (int i = 0; i < 500; i++) {
            limiter.recordFailure("user" + i + "@clinica.mx");
        }

        assertTrue(limiter.trackedKeys() <= 100);
    }

    @Test
    void aNewEmailIsStillCountedWhenTheMapIsFullOfLiveEntries() {
        for (int i = 0; i < 100; i++) {
            limiter.recordFailure("relleno" + i + "@clinica.mx");
        }

        fail("victima@clinica.mx", 10);

        assertTrue(limiter.isBlocked("victima@clinica.mx"));
        assertTrue(limiter.trackedKeys() <= 100);
    }

    @Test
    void whenFullTheOldestEntryIsEvictedToMakeRoomForTheNewOne() {
        fail("antiguo@clinica.mx", 10);
        clock.advance(Duration.ofSeconds(1));
        for (int i = 0; i < 100; i++) {
            limiter.recordFailure("relleno" + i + "@clinica.mx");
        }

        assertFalse(limiter.isBlocked("antiguo@clinica.mx"));
        assertEquals(100, limiter.trackedKeys());
    }

    @Test
    void ignoresNullOrBlankEmails() {
        limiter.recordFailure(null);
        limiter.recordFailure("   ");
        limiter.reset(null);

        assertFalse(limiter.isBlocked(null));
        assertFalse(limiter.isBlocked(""));
        assertEquals(0, limiter.trackedKeys());
    }

    static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant start) {
            this.now = start;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
