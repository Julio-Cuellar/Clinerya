package com.jclinical.payments.domain.agenda;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Vista de solo lectura de un hold de Agenda (D-4). {@code expiresAt} es un instante UTC ya
 * convertido por el adaptador con la función de I11; puede ser {@code null} si el hold no la tiene.
 */
public record HoldView(UUID holdId, HoldStatus status, Instant expiresAt) {

    public HoldView {
        Objects.requireNonNull(status, "status");
    }

    /**
     * @return {@code true} si el horario ya no está protegido para la solicitud en {@code now}:
     *         liberado, consumido, inexistente o activo pero vencido ({@code expiresAt ≤ now}).
     *         {@link HoldStatus#UNKNOWN} no cuenta como perdido.
     */
    public boolean isLostAt(Instant now) {
        return switch (status) {
            case RELEASED, CONSUMED, MISSING -> true;
            case UNKNOWN -> false;
            case ACTIVE -> expiresAt != null && !expiresAt.isAfter(now);
        };
    }
}
