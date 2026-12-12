package com.jclinical.payments.domain.jobs;

/**
 * Codigos normalizados de {@code failure_reason} y de los eventos {@code failed}/{@code suspended} de B12. Sin datos
 * personales (I9). {@code ReviewCaseService.typeForFailureReason} mapea {@link #FRAUD_TIMEOUT} a {@code FRAUD_TIMEOUT}
 * y todo lo demas a {@code RECONCILIATION}.
 */
public final class JobReasons {

    /** {@code ASSESSING → ISSUE_FAILED}: no se llego a llamar a nadie; probado sin cargo. */
    public static final String ASSESSING_ORPHANED = "ASSESSING_ORPHANED";
    /** {@code ISSUING → UNKNOWN}: pudo haberse llamado a Pey. */
    public static final String ISSUING_ORPHANED = "ISSUING_ORPHANED";
    /** R-04c: sin {@code completed} del antifraude. */
    public static final String FRAUD_TIMEOUT = "FRAUD_TIMEOUT";
    /** {@code ISSUED → EXPIRED}. */
    public static final String INTENT_EXPIRED = "INTENT_EXPIRED";
    /** Pey no conoce un cobro que Payments tiene como emitido. */
    public static final String PEY_CHARGE_NOT_FOUND = "PEY_CHARGE_NOT_FOUND";
    /** Un intent {@code ISSUED} sin {@code pey_charge_id}: no se puede consultar. */
    public static final String CHARGE_MISSING = "CHARGE_MISSING";
    /** {@code EXPIRED → CLOSED}: sin pago y el QR ya no admite pago. */
    public static final String PAYMENT_EXPIRED = "PAYMENT_EXPIRED";
    /** {@code CANCELLED → CLOSED}: sin pago y el cobro cancelado ya no admite pago. */
    public static final String CHARGE_CANCELLED_UNPAID = "CHARGE_CANCELLED_UNPAID";
    /** El cierre no se pudo probar en el plazo: revision manual. */
    public static final String CLOSE_INCONCLUSIVE = "CLOSE_INCONCLUSIVE";
    /** {@code UNKNOWN} sin webhook en el plazo: revision manual. */
    public static final String UNKNOWN_UNRESOLVED = "UNKNOWN_UNRESOLVED";

    private JobReasons() {
    }
}
