package com.jclinical.auth.domain.ports.in;

import com.jclinical.auth.domain.model.RefreshTokenResult;

/**
 * Contrato de aplicación para renovar una sesión mediante su refresh token.
 */
public interface RefreshTokenUseCase {

    /**
     * Valida y consume el refresh token, y rota la credencial cuando corresponde.
     *
     * @param refreshToken refresh token presentado por el cliente
     * @return el nuevo access token y, si hubo rotación, el nuevo refresh token
     * @throws IllegalArgumentException si falta el token, es inválido o se detecta reuso
     */
    RefreshTokenResult refresh(String refreshToken);
}
