package com.jclinical.messaging.topology;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Routing keys nuevas de la epica de pagos (plan CLINYA-2 v4.19, B15 y E14), listadas como literales para no
 * depender de que {@code DomainEventRoutingKeys} ya las tenga: su productor/consumidor llega con B6, B9, A4 y
 * K5. Cada clave debe tener (a) una cola de consumidor con {@code x-dead-letter-exchange} y
 * {@code x-dead-letter-routing-key} = la clave (ver {@link EventQueues}) y (b) un binding en
 * {@code jclinical.dlx} hacia una DLQ, que esta clase y {@code DomainEventsTopologyConfig} declaran
 * ({@code payments.dlq} para {@link #PAYMENTS}, {@code domain.events.dlq} para {@link #OTHER}). El DLX es
 * {@code direct}: solo claves literales, sin comodines. Los equipos de Payments, Automation y antifraude
 * NO deben declarar su propia DLQ para estas claves (duplicaria cada mensaje muerto): usan estas.
 */
public final class NewEventRoutingKeys {

    private NewEventRoutingKeys() {
    }

    /** Eventos y comandos {@code payment.*}, {@code payment.codi.*}, {@code payment.retry.*}. */
    public static final Set<String> PAYMENTS = Set.of(
            "payment.codi.queued",
            "payment.codi.issued",
            "payment.codi.suspended",
            "payment.codi.confirmed",
            "payment.codi.failed",
            "payment.retry.requested",
            "payment.retry.rejected",
            "payment.codi.resend.requested",
            "payment.staff_action.processed");

    /** {@code fraud.assessment.*} y {@code appointment.booking.failed}. */
    public static final Set<String> OTHER = Set.of(
            "fraud.assessment.requested",
            "fraud.assessment.completed",
            "appointment.booking.failed");

    /** Todas las claves nuevas. */
    public static Set<String> all() {
        Set<String> all = new LinkedHashSet<>(PAYMENTS);
        all.addAll(OTHER);
        return all;
    }
}
