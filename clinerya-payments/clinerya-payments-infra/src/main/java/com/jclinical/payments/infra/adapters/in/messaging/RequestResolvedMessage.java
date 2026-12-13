package com.jclinical.payments.infra.adapters.in.messaging;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;
import java.util.UUID;

/**
 * Vista que Payments tiene de {@code appointment.request.resolved} (publicado por Automation). Es un DTO propio:
 * Payments no importa clases de Automation (regla 1.6) y solo declara los campos que usa; el resto se ignora. El evento
 * no lleva {@code patientId} ni telefono (I9).
 *
 * @param outcome resultado; solo {@code PAYMENT_REQUIRED} abre el cobro
 * @param holdId cupo apartado (solo con {@code PAYMENT_REQUIRED})
 * @param doctorStaffId medico de la solicitud (solo con {@code PAYMENT_REQUIRED})
 * @param depositCents anticipo en centavos de MXN (solo con {@code PAYMENT_REQUIRED})
 * @param validUntil cota de pago: expiracion del hold, instante UTC (solo con {@code PAYMENT_REQUIRED})
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RequestResolvedMessage(UUID eventId, UUID clinicId, UUID requestId, String outcome, UUID holdId,
                                     UUID doctorStaffId, Long depositCents, Instant validUntil) {

    /** Resultado que exige anticipo antes de agendar. */
    public static final String PAYMENT_REQUIRED = "PAYMENT_REQUIRED";

    /** Verdadero solo con {@code PAYMENT_REQUIRED} y los cuatro datos del cobro completos y positivos (A1). */
    public boolean requiresPayment() {
        return PAYMENT_REQUIRED.equals(outcome) && eventId != null && clinicId != null && requestId != null
                && holdId != null && doctorStaffId != null && depositCents != null && depositCents > 0
                && validUntil != null;
    }
}
