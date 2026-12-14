package com.jclinical.auth.domain.model;

/**
 * Resultado del uso de un refresh token. Durante la ventana de gracia se entrega solo
 * un access token y {@code refreshToken} es {@code null}; en una rotación contiene el
 * nuevo refresh token que debe guardarse en la cookie.
 *
 * @param accessToken nuevo token de acceso
 * @param refreshToken nuevo token de refresco, o {@code null} durante la ventana de gracia
 */
public record RefreshTokenResult(String accessToken, String refreshToken) {
}
