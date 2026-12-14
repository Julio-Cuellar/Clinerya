package com.jclinical.payments.domain.agenda;

/** Estado de un hold de Agenda visto desde Payments (solo lectura, por id). */
public enum HoldStatus {
    /** El hold sigue activo (puede estar vencido por hora: ver {@link HoldView#isLostAt}). */
    ACTIVE,
    /** Liberado: el horario ya no está reservado para esta solicitud. */
    RELEASED,
    /** Consumido por una cita. */
    CONSUMED,
    /** No existe. */
    MISSING,
    /** Agenda no pudo responder: no se adivina, el caso queda como pago tardío genérico. */
    UNKNOWN
}
