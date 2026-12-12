package com.jclinical.payments.domain.issuance;

/** Resultado de intentar insertar un intent respetando los indices unicos (E4, E5). */
public enum CreateOutcome {
    /** Intent insertado en {@code ASSESSING}. */
    CREATED,
    /** El indice de intent vivo ya tiene otro intent para la solicitud. */
    LIVE_INTENT_EXISTS,
    /** Ya existe un intent con el mismo {@code (solicitud, attempt_number)}. */
    ATTEMPT_EXISTS,
    /** El id propuesto ya pertenece a otro intent. */
    INTENT_ID_IN_USE,
    /** El evento origen ya creo un intent. */
    SOURCE_EVENT_EXISTS
}
