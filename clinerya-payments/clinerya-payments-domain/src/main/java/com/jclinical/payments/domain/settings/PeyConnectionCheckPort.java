package com.jclinical.payments.domain.settings;

import com.jclinical.payments.domain.secret.PeyApiKey;

/** Prueba de solo lectura de una API key de Pey. */
@FunctionalInterface
public interface PeyConnectionCheckPort {

    /** Consulta a Pey y clasifica el resultado sin devolver el cuerpo de la respuesta. */
    Status check(PeyApiKey apiKey);

    /** Confirmación, rechazo de credenciales o falta de una respuesta concluyente. */
    enum Status { OK, INVALID_KEY, UNREACHABLE }
}
