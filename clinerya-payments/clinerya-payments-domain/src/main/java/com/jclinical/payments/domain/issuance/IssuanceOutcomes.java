package com.jclinical.payments.domain.issuance;

/**
 * Valores de {@code payments.consumed_commands.outcome} que escribe B6/B6b (el CHECK solo exige
 * {@code ^[A-Z][A-Z0-9_]*$}). Un replay de un comando devuelve siempre el mismo valor.
 */
public final class IssuanceOutcomes {

    /** Reserva transitoria dentro de la transaccion que reclama el comando; nunca queda confirmada. */
    public static final String PROCESSING = "PROCESSING";
    /** Se creo el intent (o ya existia por este mismo comando). */
    public static final String CREATED = "CREATED";
    /** {@code now > validUntil}: sin intent, sin PRE_QR y sin Pey (N-24). */
    public static final String REJECTED_EXPIRED = "REJECTED_EXPIRED";
    /** El indice de intent vivo ya tiene un intent para la solicitud. */
    public static final String REJECTED_LIVE_INTENT = "REJECTED_LIVE_INTENT";
    /** Ya existe un intent con ese numero de intento para la solicitud. */
    public static final String REJECTED_ATTEMPT_EXISTS = "REJECTED_ATTEMPT_EXISTS";
    /** El {@code intentId} propuesto ya pertenece a otro intent. */
    public static final String REJECTED_INTENT_ID_IN_USE = "REJECTED_INTENT_ID_IN_USE";

    private IssuanceOutcomes() {
    }
}
