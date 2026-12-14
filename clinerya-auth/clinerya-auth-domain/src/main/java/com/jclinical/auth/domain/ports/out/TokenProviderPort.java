package com.jclinical.auth.domain.ports.out;

import java.util.UUID;

/**
 * Emisión, validación y lectura de claims de los tokens de acceso y refresco.
 */
public interface TokenProviderPort {

    /**
     * Emite un token de acceso.
     *
     * @param userId identificador del usuario
     * @param email correo asociado al usuario
     * @return token de acceso firmado
     */
    String createToken(UUID userId, String email);

    /**
     * Emite un refresh token con una familia nueva.
     *
     * @param userId identificador del usuario
     * @param email correo asociado al usuario
     * @return refresh token firmado con nuevos identificadores de token y familia
     */
    String createRefreshToken(UUID userId, String email);

    /**
     * Emite un refresh token dentro de una familia existente.
     *
     * @param userId identificador del usuario
     * @param email correo asociado al usuario
     * @param familyId identificador de familia que se debe conservar
     * @return refresh token firmado con un nuevo identificador de token
     * @throws IllegalArgumentException si {@code familyId} es nulo
     */
    String createRefreshToken(UUID userId, String email, UUID familyId);

    /**
     * Valida el token y comprueba que sea de acceso, no un refresh usado como bearer.
     *
     * @param token token presentado
     * @return {@code true} si es un token de acceso vigente y válido
     */
    boolean validateAccessToken(String token);

    /**
     * Valida el token y comprueba que sea un refresh token.
     *
     * @param token token presentado
     * @return {@code true} si es un refresh token vigente y válido
     */
    boolean validateRefreshToken(String token);

    /**
     * Lee el identificador del usuario desde un token firmado.
     *
     * @param token token firmado
     * @return identificador del usuario en formato UUID
     */
    String getUserIdFromToken(String token);

    /**
     * Lee el correo desde un token firmado.
     *
     * @param token token firmado
     * @return correo asociado
     */
    String getEmailFromToken(String token);

    /**
     * Calcula cuántos milisegundos de vida le quedan al token.
     *
     * @param token token firmado
     * @return milisegundos restantes, o 0 si expiró o no es válido
     */
    long millisUntilExpiry(String token);

    /**
     * Lee el identificador de familia de un refresh token.
     *
     * @param token token firmado
     * @return UUID de familia, o {@code null} para un token legado sin el claim
     * @throws RuntimeException si el token no es válido o expiró
     * @throws IllegalArgumentException si el claim no representa un UUID
     */
    UUID getRefreshFamilyId(String token);

    /**
     * Lee el identificador único del token.
     *
     * @param token token firmado
     * @return UUID del token, o {@code null} para un token legado sin el claim
     * @throws RuntimeException si el token no es válido o expiró
     * @throws IllegalArgumentException si el claim no representa un UUID
     */
    UUID getTokenIdFromToken(String token);

    /**
     * Devuelve la vida configurada para un refresh token recién emitido.
     *
     * @return vida útil total en milisegundos
     */
    long refreshTokenLifetimeMillis();
}
