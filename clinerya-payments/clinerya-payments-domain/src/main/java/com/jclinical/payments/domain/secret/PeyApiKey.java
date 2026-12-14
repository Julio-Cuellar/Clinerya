package com.jclinical.payments.domain.secret;

import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Llave de API de Pey de una clínica. Es un secreto: solo el módulo de pagos la conoce.
 *
 * <p>No se imprime: {@link #toString()} la enmascara para que nunca llegue a un log, a una excepción
 * ni a un evento. Para usarla en la llamada a Pey hay que pedirla explícitamente con
 * {@link #reveal()}. Ningún paquete fuera de {@code com.jclinical.payments} puede depender de esta
 * clase (lo comprueba {@code PaymentsIsolationArchTest}).
 */
public final class PeyApiKey {

    private static final int VISIBLE_SUFFIX = 4;

    private final String value;

    private PeyApiKey(String value) {
        this.value = value;
    }

    public static PeyApiKey of(String value) {
        Objects.requireNonNull(value, "La llave de Pey es obligatoria");
        String trimmed = value.strip();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("La llave de Pey no puede estar vacía");
        }
        if (!trimmed.equals(value)) {
            throw new IllegalArgumentException("La llave de Pey no puede llevar espacios al inicio o al final");
        }
        return new PeyApiKey(value);
    }

    /** Devuelve el secreto en claro. Úsese solo al armar la llamada HTTP a Pey. */
    public String reveal() {
        return value;
    }

    /** Últimos caracteres, para que una persona reconozca qué llave está configurada. */
    public String hint() {
        if (value.length() <= VISIBLE_SUFFIX) {
            return "****";
        }
        return "****" + value.substring(value.length() - VISIBLE_SUFFIX);
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof PeyApiKey that)) {
            return false;
        }
        // Comparación en tiempo constante: no filtra por cuánto tarda cuántos caracteres coinciden.
        return MessageDigest.isEqual(
                value.getBytes(StandardCharsets.UTF_8), that.value.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public int hashCode() {
        return value.hashCode();
    }

    @Override
    public String toString() {
        return "PeyApiKey[" + hint() + "]";
    }
}
