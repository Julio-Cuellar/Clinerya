package com.jclinical.auth.domain.service;

import com.jclinical.core.security.TooManyLoginAttemptsException;
import com.jclinical.users.domain.model.User;
import com.jclinical.users.domain.ports.out.PasswordHasherPort;
import com.jclinical.users.domain.ports.out.UserRepositoryPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regresion de la enumeracion de usuarios: los mensajes distintos para "no existe",
 * "no activo" y "bloqueada" permitian averiguar que correos estan registrados y en que
 * estado, sin conocer ninguna credencial.
 */
class LoginServiceTest {

    private static final String PASSWORD = "Correcta123!";

    private FakeUserRepository userRepository;
    private LoginService service;
    private LoginAttemptLimiterTest.MutableClock clock;

    @BeforeEach
    void setUp() {
        userRepository = new FakeUserRepository();
        clock = new LoginAttemptLimiterTest.MutableClock(Instant.now());
        service = new LoginService(userRepository, new FakePasswordHasher(), clock);
    }

    private void failLogin(String email, int times) {
        for (int i = 0; i < times; i++) {
            assertThrows(IllegalArgumentException.class, () -> service.login(email, "otra"));
        }
    }

    private User givenUser(boolean active, LocalDateTime lockedUntil) {
        User user = User.builder()
                .id(UUID.randomUUID())
                .email("doctora@clinica.mx")
                .fullName("Doctora Demo")
                .passwordHash(FakePasswordHasher.hashOf(PASSWORD))
                .active(active)
                .emailVerified(active)
                .failedLoginAttempts(0)
                .lockedUntil(lockedUntil)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
        userRepository.save(user);
        return user;
    }

    @Test
    void usesTheSameMessageForUnknownEmailAndWrongPassword() {
        givenUser(true, null);

        String unknownEmail = assertThrows(IllegalArgumentException.class,
                () -> service.login("nadie@clinica.mx", PASSWORD)).getMessage();
        String wrongPassword = assertThrows(IllegalArgumentException.class,
                () -> service.login("doctora@clinica.mx", "otra")).getMessage();

        assertEquals(unknownEmail, wrongPassword);
        assertEquals("Credenciales incorrectas", unknownEmail);
    }

    @Test
    void doesNotRevealInactiveAccountsToSomeoneWithoutThePassword() {
        givenUser(false, null);

        String message = assertThrows(IllegalArgumentException.class,
                () -> service.login("doctora@clinica.mx", "otra")).getMessage();

        assertEquals("Credenciales incorrectas", message);
    }

    @Test
    void doesNotRevealLockedAccountsToSomeoneWithoutThePassword() {
        givenUser(true, LocalDateTime.now().plusMinutes(10));

        String message = assertThrows(IllegalArgumentException.class,
                () -> service.login("doctora@clinica.mx", "otra")).getMessage();

        assertEquals("Credenciales incorrectas", message);
    }

    @Test
    void explainsTheRealReasonOnceThePasswordIsProven() {
        givenUser(false, null);

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> service.login("doctora@clinica.mx", PASSWORD));

        assertTrue(error.getMessage().contains("no está activo"));
    }

    @Test
    void doesNotExtendTheLockWithFurtherFailedAttempts() {
        User user = givenUser(true, LocalDateTime.now().plusMinutes(10));
        LocalDateTime lockedUntilBefore = user.getLockedUntil();

        assertThrows(IllegalArgumentException.class, () -> service.login("doctora@clinica.mx", "otra"));

        User stored = userRepository.findByEmail("doctora@clinica.mx").orElseThrow();
        assertEquals(0, stored.getFailedLoginAttempts());
        assertEquals(lockedUntilBefore, stored.getLockedUntil());
    }

    @Test
    void countsFailedAttemptsWhileTheAccountIsNotLocked() {
        givenUser(true, null);

        assertThrows(IllegalArgumentException.class, () -> service.login("doctora@clinica.mx", "otra"));

        assertEquals(1, userRepository.findByEmail("doctora@clinica.mx").orElseThrow().getFailedLoginAttempts());
    }

    @Test
    void logsInAndClearsFailedAttempts() {
        givenUser(true, null);
        assertThrows(IllegalArgumentException.class, () -> service.login("doctora@clinica.mx", "otra"));

        User logged = service.login("  Doctora@Clinica.MX  ", PASSWORD);

        assertEquals(0, logged.getFailedLoginAttempts());
        assertTrue(logged.getLastLoginAt() != null);
    }

    // ---- CLINYA-97: límite de intentos fallidos por cuenta (independiente de la IP) ----

    @Test
    void afterTenFailuresTheNextAttemptIsRejectedWithTooManyAttemptsEvenWithTheRightPassword() {
        givenUser(true, null);
        failLogin("doctora@clinica.mx", 10);

        TooManyLoginAttemptsException error = assertThrows(TooManyLoginAttemptsException.class,
                () -> service.login("doctora@clinica.mx", PASSWORD));

        assertEquals("Demasiados intentos. Intenta de nuevo en unos minutos.", error.getMessage());
    }

    @Test
    void nineFailuresStillAllowTheNextAttemptToBeEvaluated() {
        givenUser(true, null);
        failLogin("doctora@clinica.mx", 9);

        assertThrows(IllegalArgumentException.class, () -> service.login("doctora@clinica.mx", "otra"));
    }

    @Test
    void anUnknownEmailAlsoCountsSoTheLimitDoesNotRevealWhichAccountsExist() {
        failLogin("nadie@clinica.mx", 10);

        assertThrows(TooManyLoginAttemptsException.class, () -> service.login("nadie@clinica.mx", PASSWORD));
    }

    @Test
    void emailsWithDifferentCaseAndSpacesShareTheSameCounter() {
        failLogin("Nadie@Clinica.MX", 4);
        failLogin("  nadie@clinica.mx ", 3);
        failLogin("NADIE@CLINICA.MX", 3);

        assertThrows(TooManyLoginAttemptsException.class, () -> service.login(" nadie@clinica.mx", "otra"));
    }

    @Test
    void failuresOfOneEmailDoNotBlockAnother() {
        givenUser(true, null);
        failLogin("nadie@clinica.mx", 10);

        User logged = service.login("doctora@clinica.mx", PASSWORD);

        assertEquals("doctora@clinica.mx", logged.getEmail());
    }

    @Test
    void aSuccessfulLoginRestartsTheCounter() {
        givenUser(true, null);
        failLogin("doctora@clinica.mx", 4);
        service.login("doctora@clinica.mx", PASSWORD);

        // Con el contador reiniciado caben otros 10 fallos antes de bloquear; sin reinicio se
        // bloquearía a partir del séptimo (4 previos + 6).
        failLogin("doctora@clinica.mx", 10);

        assertThrows(TooManyLoginAttemptsException.class, () -> service.login("doctora@clinica.mx", PASSWORD));
    }

    @Test
    void theBlockExpiresByItselfAfterFifteenMinutes() {
        failLogin("nadie@clinica.mx", 10);
        assertThrows(TooManyLoginAttemptsException.class, () -> service.login("nadie@clinica.mx", PASSWORD));

        clock.advance(Duration.ofMinutes(15));

        assertThrows(IllegalArgumentException.class, () -> service.login("nadie@clinica.mx", PASSWORD));
    }

    @Test
    void failuresOutsideTheWindowDoNotAccumulate() {
        failLogin("nadie@clinica.mx", 9);
        clock.advance(Duration.ofMinutes(16));

        failLogin("nadie@clinica.mx", 9);

        assertThrows(IllegalArgumentException.class, () -> service.login("nadie@clinica.mx", "otra"));
    }

    @Test
    void aBlockedAttemptNeverReachesTheRepositoryOrRegistersAnotherFailureOnTheAccount() {
        User user = givenUser(true, null);
        failLogin("doctora@clinica.mx", 10);
        int attemptsBefore = userRepository.findByEmail("doctora@clinica.mx").orElseThrow().getFailedLoginAttempts();
        int savesBefore = userRepository.saves;

        assertThrows(TooManyLoginAttemptsException.class, () -> service.login("doctora@clinica.mx", "otra"));

        assertEquals(attemptsBefore, user.getFailedLoginAttempts());
        assertEquals(savesBefore, userRepository.saves);
    }

    @Test
    void validationErrorsForMissingFieldsAreNotCountedAsFailedAttempts() {
        for (int i = 0; i < 12; i++) {
            assertThrows(IllegalArgumentException.class, () -> service.login("nadie@clinica.mx", " "));
        }

        assertThrows(IllegalArgumentException.class, () -> service.login("nadie@clinica.mx", "otra"));
    }

    /** Hash reversible de mentira: los tests no necesitan el coste real de bcrypt. */
    private static final class FakePasswordHasher implements PasswordHasherPort {
        static String hashOf(String raw) {
            return "hash:" + raw;
        }

        @Override
        public String hash(String rawPassword) {
            return hashOf(rawPassword);
        }

        @Override
        public boolean matches(String rawPassword, String securedPassword) {
            return securedPassword != null && securedPassword.equals(hashOf(rawPassword));
        }
    }

    private static final class FakeUserRepository implements UserRepositoryPort {
        private final Map<String, User> byEmail = new HashMap<>();

        int saves;

        @Override
        public User save(User user) {
            saves++;
            byEmail.put(user.getEmail().toLowerCase(), user);
            return user;
        }

        @Override
        public Optional<User> findByEmail(String email) {
            return Optional.ofNullable(byEmail.get(email == null ? null : email.toLowerCase()));
        }

        @Override
        public Optional<User> findById(UUID id) {
            return byEmail.values().stream().filter(user -> user.getId().equals(id)).findFirst();
        }

        @Override
        public boolean existsByEmail(String email) {
            return findByEmail(email).isPresent();
        }

        @Override
        public Optional<User> findByPasswordResetTokenHash(String tokenHash) {
            return Optional.empty();
        }
    }
}
