package com.jclinical.payments.domain.jobs;

/** Contadores de los jobs de B12 (acumulados desde el arranque). Sin etiquetas con datos de pago. */
public enum JobMetric {
    /** {@code ASSESSING → ISSUE_FAILED} por intent huerfano (R-04b). */
    ASSESSING_FAILED,
    /** {@code ISSUING → UNKNOWN} por intent huerfano. */
    ISSUING_TO_UNKNOWN,
    /** {@code RISK_PENDING → REVIEW_REQUIRED} por {@code FRAUD_TIMEOUT} (R-04c). */
    FRAUD_TIMEOUT,
    /** {@code ISSUED → EXPIRED}. */
    ISSUED_EXPIRED,
    /** Expiracion frenada por una fila de la bandeja sin resolver. */
    EXPIRY_BLOCKED,
    /** Expiracion o cierre diferidos porque {@code getCharge} no fue concluyente. */
    EXPIRY_DEFERRED,
    /** Pagos que el webhook no trajo y {@code getCharge} encontro (entran a la bandeja). */
    PAYMENTS_RECOVERED,
    /** {@code EXPIRED/CANCELLED → CLOSED}. */
    CLOSED,
    /** {@code UNKNOWN → REVIEW_REQUIRED} por falta de webhook en el plazo. */
    UNKNOWN_TO_REVIEW,
    /** Cualquier otro paso a revision manual (anomalia del cobro, cierre no concluyente). */
    SENT_TO_REVIEW,
    /** Casos de revision creados por B11 para intents en {@code REVIEW_REQUIRED}. */
    CASES_CREATED,
    /** Una etapa de los jobs fallo con una excepcion tecnica. */
    STAGE_FAILED
}
