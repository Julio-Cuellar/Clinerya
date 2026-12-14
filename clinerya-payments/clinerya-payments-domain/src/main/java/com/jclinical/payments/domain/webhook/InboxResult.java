package com.jclinical.payments.domain.webhook;

public enum InboxResult {
    /** Primera vez que se ve este webhook-id. */
    NEW,
    /** El mismo webhook-id ya estaba: Pey reintentó la entrega. */
    REPLAY,
    /** webhook-id nuevo para una transacción y tipo ya recibidos. Se guarda marcado para B14. */
    DUPLICATE_TRANSACTION
}
