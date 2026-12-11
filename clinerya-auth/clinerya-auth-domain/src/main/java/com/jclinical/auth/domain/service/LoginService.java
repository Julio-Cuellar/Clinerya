package com.jclinical.auth.domain.service;

import com.jclinical.auth.domain.ports.in.LoginUseCase;
import com.jclinical.core.security.TooManyLoginAttemptsException;
import com.jclinical.users.domain.model.User;
import com.jclinical.users.domain.ports.out.PasswordHasherPort;
import com.jclinical.users.domain.ports.out.UserRepositoryPort;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

/**
 * Caso de uso de inicio de sesión.
 *
 * <p>Además del bloqueo por cuenta existente (5 fallos, 15 minutos, solo para correos que existen),
 * limita los intentos FALLIDOS por correo normalizado, existan o no, para frenar la fuerza bruta
 * aunque el atacante rote de IP: tras {@value #MAX_FAILED_ATTEMPTS} fallos en
 * {@value #WINDOW_MINUTES} minutos se rechaza el siguiente intento con
 * {@link TooManyLoginAttemptsException} (HTTP 429) sin tocar el repositorio ni el hasher, incluso
 * si la contraseña fuera correcta. Un login correcto reinicia el contador.
 *
 * <p><strong>El contador es en memoria</strong> (ver {@link LoginAttemptLimiter}): vale por
 * instancia, no se comparte entre réplicas y se pierde al reiniciar.
 */
public class LoginService implements LoginUseCase {

    static final int MAX_FAILED_ATTEMPTS = 10;
    static final int WINDOW_MINUTES = 15;
    private static final int MAX_TRACKED_EMAILS = 10_000;

    /**
     * Un único mensaje para "no existe", "contraseña incorrecta" y cualquier otro fallo
     * previo a comprobar la contraseña. Antes se distinguía entre esos casos, lo que
     * permitía averiguar qué correos están registrados y en qué estado, sin conocer
     * ninguna credencial.
     */
    private static final String GENERIC_FAILURE = "Credenciales incorrectas";

    private final UserRepositoryPort userRepository;
    private final PasswordHasherPort passwordHasher;
    private final LoginAttemptLimiter attemptLimiter;

    /**
     * Hash de descarte para gastar el mismo tiempo de bcrypt cuando el correo no existe.
     * Sin él, un correo no registrado responde muchísimo más rápido que uno registrado y
     * el mensaje unificado no sirve de nada: el reloj delata la diferencia.
     */
    private final String dummyHash;

    public LoginService(UserRepositoryPort userRepository, PasswordHasherPort passwordHasher) {
        this(userRepository, passwordHasher, Clock.systemUTC());
    }

    public LoginService(UserRepositoryPort userRepository, PasswordHasherPort passwordHasher, Clock clock) {
        this.userRepository = userRepository;
        this.passwordHasher = passwordHasher;
        this.attemptLimiter = new LoginAttemptLimiter(
                clock, MAX_FAILED_ATTEMPTS, Duration.ofMinutes(WINDOW_MINUTES), MAX_TRACKED_EMAILS);
        this.dummyHash = passwordHasher.hash(UUID.randomUUID().toString());
    }

    @Override
    public User login(String email, String password) {
        if (email == null || email.trim().isEmpty() || password == null || password.trim().isEmpty()) {
            throw new IllegalArgumentException("El correo y la contraseña son obligatorios");
        }

        // Antes de cualquier consulta o bcrypt: un correo agotado no cuesta nada ni revela nada.
        if (attemptLimiter.isBlocked(email)) {
            throw new TooManyLoginAttemptsException();
        }

        Optional<User> found = userRepository.findByEmail(email.trim().toLowerCase(java.util.Locale.ROOT));
        if (found.isEmpty()) {
            passwordHasher.matches(password, dummyHash);
            attemptLimiter.recordFailure(email);
            throw new IllegalArgumentException(GENERIC_FAILURE);
        }

        User user = found.get();
        LocalDateTime now = LocalDateTime.now();
        boolean locked = user.isLocked(now);

        if (!passwordHasher.matches(password, user.getPasswordHash())) {
            // Una cuenta ya bloqueada no debe seguir acumulando intentos: eso permitiría
            // extender el bloqueo indefinidamente desde fuera.
            if (!locked) {
                user.registerFailedLoginAttempt(now);
                userRepository.save(user);
            }
            attemptLimiter.recordFailure(email);
            throw new IllegalArgumentException(GENERIC_FAILURE);
        }

        // Contraseña demostrada: el contador de fallos de este correo vuelve a cero.
        attemptLimiter.reset(email);

        // A partir de aquí quien llama demostró conocer la contraseña, así que un mensaje
        // específico ya no revela nada que no supiera: puede decirle por qué no entra.
        if (locked) {
            throw new IllegalStateException("Cuenta bloqueada temporalmente debido a múltiples intentos fallidos");
        }
        if (!user.isActive()) {
            throw new IllegalStateException("El usuario no está activo o no ha confirmado su correo electrónico");
        }

        user.resetFailedLoginAttempts();
        user.setLastLoginAt(now);
        user.setUpdatedAt(now);
        return userRepository.save(user);
    }
}
