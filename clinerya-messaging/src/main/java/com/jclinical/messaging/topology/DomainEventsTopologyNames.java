package com.jclinical.messaging.topology;

/** Nombres de las colas que declara {@code clinerya-messaging} (contrato con monitoreo y con B6/B9/A4/K5). */
public final class DomainEventsTopologyNames {

    private DomainEventsTopologyNames() {
    }

    /** Buzon temporal de claves sin consumidor (TTL 7 dias, longitud maxima, alerta si tiene mensajes). */
    public static final String UNCONSUMED_QUEUE = "domain.unconsumed";

    /** DLQ de {@code payment.*}, {@code payment.codi.*}, {@code payment.retry.*}; alerta si profundidad {@literal >} 0. */
    public static final String PAYMENTS_DLQ = "payments.dlq";

    /** DLQ de {@code fraud.assessment.*} y {@code appointment.booking.failed}. */
    public static final String DOMAIN_EVENTS_DLQ = "domain.events.dlq";

    /** TTL del buzon {@code domain.unconsumed}: 7 dias en milisegundos. */
    public static final long UNCONSUMED_TTL_MS = 7L * 24 * 60 * 60 * 1000;

    /** Longitud maxima del buzon, en mensajes. Al llegar, el broker descarta los mas antiguos (drop-head). */
    public static final int UNCONSUMED_MAX_LENGTH = 10_000;
}
