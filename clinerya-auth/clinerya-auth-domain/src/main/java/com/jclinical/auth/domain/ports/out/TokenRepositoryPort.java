package com.jclinical.auth.domain.ports.out;

import java.time.Instant;
import java.util.UUID;

/**
 * Persistencia de tokens usados o revocados y de familias de refresh revocadas.
 */
public interface TokenRepositoryPort {

    /**
     * Agrega el token a la lista de revocación hasta que expire.
     *
     * @param token token cuyo hash se conserva
     * @param expirationTimeMs milisegundos restantes de vigencia
     */
    void blacklistToken(String token, long expirationTimeMs);

    /**
     * Indica si el token está en la lista de revocación y todavía no expiró.
     *
     * @param token token que se consulta
     * @return {@code true} si está revocado
     */
    boolean isBlacklisted(String token);

    /**
     * Marca de forma atómica el primer uso del token.
     *
     * @param token token cuyo hash se guarda
     * @param expirationTimeMs milisegundos restantes de vigencia
     * @return {@code true} solo para la operación que insertó el registro
     */
    boolean markUsed(String token, long expirationTimeMs);

    /**
     * Obtiene el instante en que se usó o revocó el token.
     *
     * @param token token que se consulta
     * @return instante del registro, o {@code null} si no existe
     */
    Instant usedAt(String token);

    /**
     * Indica si la familia del refresh fue revocada y su registro sigue vigente.
     *
     * @param familyId identificador de la familia
     * @return {@code true} si la familia está revocada
     */
    boolean isRefreshFamilyRevoked(UUID familyId);

    /**
     * Revoca una familia de refresh de forma idempotente hasta que venza su vida útil.
     *
     * @param familyId identificador de la familia
     * @param expirationTimeMs vida útil restante de la familia en milisegundos
     */
    void revokeRefreshFamily(UUID familyId, long expirationTimeMs);
}
