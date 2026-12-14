package com.jclinical.payments.domain.review;

import java.util.UUID;

/** Un caso con dinero (transacción primaria, duplicada o tardía) no se resuelve sin disposición contable. */
public class DispositionRequiredException extends IllegalStateException {

    public DispositionRequiredException(UUID caseId) {
        super("El caso " + caseId + " tiene dinero asociado y exige una disposición contable antes de resolverse");
    }
}
