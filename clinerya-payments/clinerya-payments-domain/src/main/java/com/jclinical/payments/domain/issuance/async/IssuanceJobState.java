package com.jclinical.payments.domain.issuance.async;

/**
 * Estado de la fila de trabajo {@code payments.payment_issuance_jobs}. Es distinto del estado del intent.
 * Solo {@link #READY} y {@link #LEASED} (antes de la barrera) pueden volver a ejecutarse; nada vuelve a
 * {@code READY} despues de {@link #CALL_STARTED}.
 */
public enum IssuanceJobState {
    /** Esperando a un worker. */
    READY,
    /** Un worker tiene el lease (generacion vigente) y prepara la emision: antifraude, renovacion del hold. */
    LEASED,
    /** Barrera irreversible cruzada: el POST a Pey pudo salir; nunca se reintenta. */
    CALL_STARTED,
    /** Resultado terminal registrado (cobro emitido, fallo seguro o UNKNOWN ya publicado). */
    DONE,
    /** Requiere un operador (snapshot inconsistente, resultado tardio no entregable, conflicto). */
    NEEDS_REVIEW;

    /** Cuenta para el cupo de cola: todo lo que aun no termino. */
    public boolean isLive() {
        return this == READY || this == LEASED || this == CALL_STARTED;
    }
}
