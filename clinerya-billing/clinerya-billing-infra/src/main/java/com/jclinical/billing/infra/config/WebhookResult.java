package com.jclinical.billing.infra.config;

/** Qué pasó con un webhook de Stripe; en los tres casos el endpoint responde 200. */
public enum WebhookResult {
    /** Evento nuevo y soportado: se aplicó. */
    PROCESSED,
    /** El evento ya estaba en la bandeja de entrada: no se vuelve a procesar. */
    DUPLICATE_EVENT,
    /** Evento nuevo de un tipo que el sistema no usa: solo se registró. */
    UNSUPPORTED_EVENT
}
