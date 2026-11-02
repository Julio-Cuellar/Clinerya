package com.jclinical.users.domain.model;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UserTest {

    private final LocalDateTime now = LocalDateTime.of(2026, 5, 1, 10, 0);

    // ---------- verificacion de correo ----------

    @Test
    void verifyEmailActivatesUserAndClearsToken() {
        User user = User.builder().verificationToken("ABC123")
                .verificationTokenExpiresAt(LocalDateTime.now().plusMinutes(5)).build();

        user.verifyEmail();

        assertTrue(user.isEmailVerified());
        assertTrue(user.isActive());
        assertNull(user.getVerificationToken());
        assertNull(user.getVerificationTokenExpiresAt());
    }

    @Test
    void generateVerificationTokenRejectsBlankToken() {
        User user = new User();

        assertThrows(IllegalArgumentException.class, () -> user.generateVerificationToken(null, 15));
        assertThrows(IllegalArgumentException.class, () -> user.generateVerificationToken("  ", 15));
    }

    @Test
    void generateVerificationTokenSetsTokenAndExpiration() {
        User user = new User();

        user.generateVerificationToken("ABC123", 15);

        assertEquals("ABC123", user.getVerificationToken());
        assertTrue(user.getVerificationTokenExpiresAt().isAfter(LocalDateTime.now().plusMinutes(14)));
    }

    @Test
    void verifyEmailWithTokenRejectsWrongOrMissingToken() {
        User user = new User();
        assertThrows(IllegalArgumentException.class, () -> user.verifyEmailWithToken("ABC123"));

        user.generateVerificationToken("ABC123", 15);
        assertThrows(IllegalArgumentException.class, () -> user.verifyEmailWithToken("OTRO00"));
        assertFalse(user.isEmailVerified());
    }

    @Test
    void verifyEmailWithTokenRejectsExpiredToken() {
        User user = new User();
        user.generateVerificationToken("ABC123", 15);
        user.setVerificationTokenExpiresAt(LocalDateTime.now().minusSeconds(1));

        assertThrows(IllegalStateException.class, () -> user.verifyEmailWithToken("ABC123"));
        assertFalse(user.isEmailVerified());
    }

    @Test
    void verifyEmailWithTokenRejectsTokenWithoutExpiration() {
        User user = User.builder().verificationToken("ABC123").build();

        assertThrows(IllegalStateException.class, () -> user.verifyEmailWithToken("ABC123"));
    }

    @Test
    void verifyEmailWithValidTokenActivatesUser() {
        User user = new User();
        user.generateVerificationToken("ABC123", 15);

        user.verifyEmailWithToken("ABC123");

        assertTrue(user.isEmailVerified());
        assertTrue(user.isActive());
    }

    // ---------- bloqueo por intentos fallidos ----------

    @Test
    void locksAccountForFifteenMinutesAfterFiveFailedAttempts() {
        User user = new User();

        for (int i = 0; i < 4; i++) {
            user.registerFailedLoginAttempt(now);
        }
        assertEquals(4, user.getFailedLoginAttempts());
        assertFalse(user.isLocked(now));

        user.registerFailedLoginAttempt(now);

        assertEquals(5, user.getFailedLoginAttempts());
        assertEquals(now.plusMinutes(15), user.getLockedUntil());
        assertTrue(user.isLocked(now.plusMinutes(14)));
        assertFalse(user.isLocked(now.plusMinutes(15)));
        assertFalse(user.isLocked(now.plusMinutes(16)));
    }

    @Test
    void isLockedIsFalseWithoutLockTime() {
        assertFalse(new User().isLocked(now));
    }

    @Test
    void resetFailedLoginAttemptsClearsLock() {
        User user = new User();
        for (int i = 0; i < 5; i++) {
            user.registerFailedLoginAttempt(now);
        }

        user.resetFailedLoginAttempts();

        assertEquals(0, user.getFailedLoginAttempts());
        assertNull(user.getLockedUntil());
        assertFalse(user.isLocked(now));
    }

    // ---------- tema ----------

    @Test
    void changeThemeUpdatesPreference() {
        User user = User.builder().themePreference(Theme.LIGHT).build();

        user.changeTheme(Theme.DARK);

        assertEquals(Theme.DARK, user.getThemePreference());
        assertNotNull(user.getUpdatedAt());
    }

    // ---------- restablecer contrasena ----------

    @Test
    void issuePasswordResetStoresHashAndExpiration() {
        User user = new User();

        user.issuePasswordReset("hash", 30);

        assertEquals("hash", user.getPasswordResetTokenHash());
        assertTrue(user.getPasswordResetTokenExpiresAt().isAfter(LocalDateTime.now().plusMinutes(29)));
    }

    @Test
    void resetPasswordRequiresAnActiveResetRequest() {
        User user = User.builder().passwordHash("anterior").build();

        assertThrows(IllegalStateException.class, () -> user.resetPassword("nuevo"));

        user.issuePasswordReset("hash", 30);
        user.setPasswordResetTokenExpiresAt(LocalDateTime.now().minusSeconds(1));
        assertThrows(IllegalStateException.class, () -> user.resetPassword("nuevo"));
        assertEquals("anterior", user.getPasswordHash());
    }

    @Test
    void resetPasswordReplacesHashConsumesTokenAndUnlocksAccount() {
        User user = User.builder().passwordHash("anterior").build();
        for (int i = 0; i < 5; i++) {
            user.registerFailedLoginAttempt(now);
        }
        user.issuePasswordReset("hash", 30);

        user.resetPassword("nuevo");

        assertEquals("nuevo", user.getPasswordHash());
        assertNull(user.getPasswordResetTokenHash());
        assertNull(user.getPasswordResetTokenExpiresAt());
        assertEquals(0, user.getFailedLoginAttempts());
        assertNull(user.getLockedUntil());
    }

    @Test
    void preRegistrationExpiresOnlyAfterItsDeadline() {
        assertFalse(UserPreRegistration.builder().build().isExpired());
        assertFalse(UserPreRegistration.builder()
                .verificationTokenExpiresAt(LocalDateTime.now().plusMinutes(1)).build().isExpired());
        assertTrue(UserPreRegistration.builder()
                .verificationTokenExpiresAt(LocalDateTime.now().minusSeconds(1)).build().isExpired());
    }
}
