package com.jclinical.payments.domain.jobs;

/** Lo que hizo una ejecucion de los jobs: transiciones por etapa y etapas que fallaron. */
public record JobsReport(int assessingFailed, int issuingToUnknown, int fraudTimeouts, int issuedExpired,
                         int closed, int unknownToReview, int casesCreated, int failedStages) {

    /** @return {@code true} si alguna etapa cambio el estado de algun intent o creo algun caso */
    public boolean anyTransition() {
        return assessingFailed + issuingToUnknown + fraudTimeouts + issuedExpired + closed + unknownToReview
                + casesCreated > 0;
    }
}
