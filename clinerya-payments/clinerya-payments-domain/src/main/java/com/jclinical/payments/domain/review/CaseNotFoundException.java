package com.jclinical.payments.domain.review;

import java.util.UUID;

/** El caso no existe o pertenece a otra clínica (no se distingue, para no filtrar existencia entre tenants). */
public class CaseNotFoundException extends RuntimeException {

    public CaseNotFoundException(UUID caseId) {
        super("No existe el caso " + caseId);
    }
}
