package com.jclinical.auth.infra.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.http.MediaType;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;

/**
 * Responde 401 cuando falta el token de acceso o ya no es válido. Sin esto Spring contesta 403,
 * y el cliente solo renueva la sesión con la cookie de refresco ante un 401: al vencer el token
 * (30 min) la app cerraba la sesión en lugar de renovarla. El 403 queda para quien sí está
 * autenticado pero no tiene permiso.
 */
@Component
public class UnauthorizedEntryPoint implements AuthenticationEntryPoint {

    private static final String BODY =
            "{\"message\":\"Tu sesión expiró. Inicia sesión de nuevo.\",\"code\":\"UNAUTHENTICATED\"}";

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException authException)
            throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        // El motivo interno (token vencido, firma inválida...) no se expone al cliente.
        response.getWriter().write(BODY);
    }
}
