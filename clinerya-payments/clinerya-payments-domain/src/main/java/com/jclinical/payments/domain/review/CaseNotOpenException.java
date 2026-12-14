package com.jclinical.payments.domain.review;

import java.util.UUID;

/** La acción exige un caso {@code OPEN} y el caso ya está resuelto (o cambió). */
public class CaseNotOpenException extends IllegalStateException {

    public CaseNotOpenException(UUID caseId) {
        super("El caso " + caseId + " ya no está abierto");
    }
}
