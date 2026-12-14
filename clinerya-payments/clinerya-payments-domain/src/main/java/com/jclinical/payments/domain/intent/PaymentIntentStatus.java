package com.jclinical.payments.domain.intent;

import java.util.Objects;

/**
 * Estados del {@code PaymentIntent} (plan CLINYA-2 v4.19, §4). Los nombres coinciden carácter por
 * carácter con el {@code CHECK ck_payment_intents_status} de {@code payments.payment_intents}
 * (migración M-unknown) y se guardan tal cual en la columna {@code status}.
 *
 * <p>Un estado es <em>vivo</em> si bloquea la creación de un intent nuevo para la misma solicitud:
 * son todos salvo {@link #ISSUE_FAILED} y {@link #CLOSED}. Es el mismo predicado del índice único
 * parcial {@code ux_payment_intents_live_request}.
 */
public enum PaymentIntentStatus {
    /** H3: orden aceptada y encolada; aun no se evalua ni se llama a nadie. Nunca se llama a Pey desde aqui. */
    QUEUED,
    /** Intent creado; espera la evaluación PRE_QR del antifraude. */
    ASSESSING,
    /** PRE_QR permitió emitir; se renueva el hold y se llama a Pey. */
    ISSUING,
    /** Pey confirmó el cobro; hay {@code pey_charge_id} y {@code expires_at}. */
    ISSUED,
    /** No se emitió cobro y está probado que no existe cargo. Terminal; libera la solicitud. */
    ISSUE_FAILED,
    /** Respuesta ambigua de Pey: nunca se reemite a ciegas; se concilia con {@code getCharge}. */
    UNKNOWN,
    /** Pago recibido; espera el resultado POST_WEBHOOK del antifraude. */
    RISK_PENDING,
    /** Pago liquidado y aprobado; se emite {@code confirmed}. */
    PAID,
    /** Requiere revisión manual (caso abierto). */
    REVIEW_REQUIRED,
    /** Venció la vigencia del cobro sin pago. */
    EXPIRED,
    /** Cobro cancelado; sigue bloqueando hasta probar que ya no es cobrable. */
    CANCELLED,
    /** Probado que no liquidó y que el cobro ya no es cobrable. Terminal; libera la solicitud. */
    CLOSED;

    /**
     * @return {@code true} si el estado bloquea un intent nuevo para la misma solicitud (todos salvo
     *         {@link #ISSUE_FAILED} y {@link #CLOSED}).
     */
    public boolean isLive() {
        return this != ISSUE_FAILED && this != CLOSED;
    }

    /**
     * Convierte el valor guardado en {@code payments.payment_intents.status}.
     *
     * @throws NullPointerException si el valor es nulo
     * @throws IllegalArgumentException si el valor no es un estado conocido
     */
    public static PaymentIntentStatus fromDatabase(String value) {
        Objects.requireNonNull(value, "El estado del intent es obligatorio");
        return valueOf(value);
    }
}
