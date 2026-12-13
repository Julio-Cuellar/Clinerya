package com.jclinical.core.events;

import java.time.Instant;
import java.util.UUID;

/**
 * {@code appointment.booking.failed}: hubo un pago confirmado ({@code payment.codi.confirmed}) que no pudo
 * convertirse en cita (D-3, F-01: nunca se descarta en silencio). Productor: Automation (A5), en la misma TX del
 * inbox. Consumidor: Payments (B11: abre el caso con disposicion contable). Sin PII (I9).
 * <p>
 * {@code eventId} es determinista (UUIDv5 de {@code intentId} y el nombre del evento): un {@code confirmed}
 * duplicado produce el mismo id y el consumidor lo deduplica.
 *
 * @param holdId hold que se intento reservar; null si la solicitud no existe
 * @param reason {@code SLOT_TAKEN}, {@code START_IN_PAST}, {@code DOCTOR_INACTIVE}, {@code HOLD_RELEASED},
 *               {@code HOLD_UNAVAILABLE} (rechazo de Agenda sin detalle) o {@code REQUEST_NOT_BOOKABLE}
 */
public record AppointmentBookingFailedEvent(
        UUID eventId,
        UUID clinicId,
        UUID requestId,
        UUID intentId,
        int attemptNumber,
        UUID holdId,
        String reason,
        Instant occurredAt
) {
    /** El pago no corresponde al intento ni al estado vigente de la solicitud. */
    public static final String REQUEST_NOT_BOOKABLE = "REQUEST_NOT_BOOKABLE";
}
