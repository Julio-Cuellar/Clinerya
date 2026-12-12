package com.jclinical.payments.domain.review;

import java.util.Objects;
import java.util.UUID;

/**
 * Quien ejecuta una acción sobre casos o reembolsos. {@code administrator} lo resuelve la capa web
 * desde el rol del token (el dominio no conoce Spring); el filtrado por {@code clinic_id} del token
 * es responsabilidad de esa capa (IDOR, §9).
 */
public record CaseActor(UUID staffId, boolean administrator) {

    public CaseActor {
        Objects.requireNonNull(staffId, "staffId");
    }

    /** @throws NotAuthorizedException si no es administrador */
    public void requireAdministrator() {
        if (!administrator) {
            throw new NotAuthorizedException("Se requiere rol administrador");
        }
    }
}
