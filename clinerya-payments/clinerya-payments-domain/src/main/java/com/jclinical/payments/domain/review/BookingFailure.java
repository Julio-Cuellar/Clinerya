package com.jclinical.payments.domain.review;

import java.util.Objects;
import java.util.UUID;

/**
 * Contenido de {@code appointment.booking.failed(intentId, holdId, motivo)} (D-3, N-17/N-19) tal como
 * lo recibe Payments. {@code reason} es un código normalizado: {@code SLOT_LOST} (otro ocupó el
 * horario) u otro ({@code REQUEST_NOT_BOOKABLE}, cita en el pasado…). Sin datos personales.
 */
public record BookingFailure(UUID intentId, UUID holdId, String reason) {

    public static final String SLOT_LOST = "SLOT_LOST";

    public BookingFailure {
        Objects.requireNonNull(intentId, "intentId");
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("reason es obligatorio");
        }
    }

    public boolean isSlotLost() {
        return SLOT_LOST.equalsIgnoreCase(reason);
    }
}
