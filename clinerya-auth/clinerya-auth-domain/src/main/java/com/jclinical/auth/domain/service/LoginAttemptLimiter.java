package com.jclinical.auth.domain.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;

/**
 * Contador de intentos de login FALLIDOS por correo normalizado (trim + minúsculas), exista o no
 * la cuenta, para que el límite no revele qué correos están registrados.
 *
 * <p>Complementa al límite por IP de {@code RateLimitingFilter}: ese depende de la dirección del
 * cliente (falsificable cuando la API queda expuesta sin proxy y se confía en
 * {@code X-Forwarded-For}); este depende solo de la cuenta atacada, así que cambiar de IP no lo
 * esquiva.
 *
 * <p>Semántica: ventana fija que arranca en el primer fallo. Al llegar a {@code maxFailures} el
 * correo queda bloqueado hasta que la ventana vence; los intentos bloqueados no se contabilizan,
 * por lo que no prolongan el bloqueo. Un login correcto lo reinicia ({@link #reset(String)}).
 *
 * <p><strong>Es en memoria y por instancia</strong>: no se comparte entre réplicas ni sobrevive a
 * un reinicio. Con varias instancias el límite efectivo es {@code maxFailures} por instancia.
 * La memoria está acotada a {@code maxTrackedKeys}: las entradas vencidas se limpian (como mucho
 * una vez por minuto, y siempre que el mapa se llena) y, si aun así está lleno, se expulsa la
 * entrada más antigua para que un correo nuevo SIEMPRE se cuente (si no, llenar el mapa con
 * correos distintos permitiría esquivar el límite sobre otro correo). El mapa conserva el orden
 * de inserción, que coincide con el inicio de ventana, así que expulsar es O(1).
 */
final class LoginAttemptLimiter {

    private static final Duration SWEEP_INTERVAL = Duration.ofMinutes(1);

    private record Window(Instant start, int failures) {
    }

    private final Clock clock;
    private final int maxFailures;
    private final Duration window;
    private final int maxTrackedKeys;
    private final Map<String, Window> entries = new LinkedHashMap<>();
    private Instant lastSweep;

    LoginAttemptLimiter(Clock clock, int maxFailures, Duration window, int maxTrackedKeys) {
        this.clock = clock;
        this.maxFailures = maxFailures;
        this.window = window;
        this.maxTrackedKeys = maxTrackedKeys;
        this.lastSweep = clock.instant();
    }

    synchronized boolean isBlocked(String email) {
        String key = normalize(email);
        if (key == null) {
            return false;
        }
        Window current = entries.get(key);
        if (current == null) {
            return false;
        }
        if (isExpired(current, clock.instant())) {
            entries.remove(key);
            return false;
        }
        return current.failures() >= maxFailures;
    }

    synchronized void recordFailure(String email) {
        String key = normalize(email);
        if (key == null) {
            return;
        }
        Instant now = clock.instant();
        if (entries.size() >= maxTrackedKeys || !now.isBefore(lastSweep.plus(SWEEP_INTERVAL))) {
            sweep(now);
        }
        Window current = entries.get(key);
        if (current == null) {
            if (entries.size() >= maxTrackedKeys) {
                evictOldest();
            }
            entries.put(key, new Window(now, 1));
            return;
        }
        if (current.failures() < maxFailures) {
            entries.put(key, new Window(current.start(), current.failures() + 1));
        }
    }

    synchronized void reset(String email) {
        String key = normalize(email);
        if (key != null) {
            entries.remove(key);
        }
    }

    synchronized int trackedKeys() {
        return entries.size();
    }

    private void sweep(Instant now) {
        // Orden de inserción == orden de inicio de ventana: basta con parar en la primera vigente.
        for (Iterator<Window> it = entries.values().iterator(); it.hasNext(); ) {
            if (!isExpired(it.next(), now)) {
                break;
            }
            it.remove();
        }
        lastSweep = now;
    }

    private void evictOldest() {
        Iterator<Window> it = entries.values().iterator();
        if (it.hasNext()) {
            it.next();
            it.remove();
        }
    }

    private boolean isExpired(Window entry, Instant now) {
        return !now.isBefore(entry.start().plus(window));
    }

    private static String normalize(String email) {
        if (email == null) {
            return null;
        }
        String trimmed = email.trim();
        return trimmed.isEmpty() ? null : trimmed.toLowerCase(Locale.ROOT);
    }
}
