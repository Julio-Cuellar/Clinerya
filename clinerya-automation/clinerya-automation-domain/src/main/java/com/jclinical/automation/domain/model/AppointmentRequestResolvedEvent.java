package com.jclinical.automation.domain.model;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * El medico respondio una solicitud (o vencio su plazo). La conversacion del paciente reacciona a
 * este evento; viaja por el outbox, asi que puede llegar mas de una vez.
 * <p>
 * Contrato ampliado por el plan de pagos (A1): {@code holdId}, {@code doctorStaffId}, {@code depositCents} y
 * {@code validUntil} son opcionales. Los mensajes antiguos del outbox no los traen (quedan en {@code null}) y
 * nunca equivalen a una exigencia de pago: solo {@link Outcome#PAYMENT_REQUIRED} con todos sus campos obliga a
 * Payments a crear un intent ({@link #requiresPayment()}). El evento no lleva {@code patientId}, telefono ni
 * nombre del paciente (I9): Payments los obtiene por un puerto de lectura de Automation con {@code requestId}.
 *
 * @param holdId apartado vigente de la solicitud (el elegido, si el paciente eligio una opcion)
 * @param doctorStaffId medico al que se atribuye la venta
 * @param depositCents anticipo en centavos de MXN; solo con {@code PAYMENT_REQUIRED} (y en el vencimiento de una
 *                     solicitud que lo esperaba, para avisar al paciente)
 * @param validUntil cota de pago: instante UTC de vencimiento del apartado (I12), sin margen
 */
public record AppointmentRequestResolvedEvent(
        UUID eventId,
        UUID clinicId,
        UUID requestId,
        UUID conversationId,
        Outcome outcome,
        String doctorName,
        LocalDateTime start,
        LocalDateTime end,
        String reason,
        List<AvailableSlot> options,
        LocalDateTime occurredAt,
        UUID holdId,
        UUID doctorStaffId,
        Long depositCents,
        Instant validUntil
) {

    public enum Outcome {
        BOOKED,
        REJECTED,
        OPTIONS_PROPOSED,
        EXPIRED,
        /**
         * El anticipo es obligatorio: la cita NO esta agendada y no se confirma al paciente hasta
         * {@code payment.codi.confirmed}.
         */
        PAYMENT_REQUIRED
    }

    public AppointmentRequestResolvedEvent {
        options = options == null ? List.of() : List.copyOf(options);
    }

    /** Contrato anterior al plan de pagos: sin apartado, medico, anticipo ni cota de pago. */
    public AppointmentRequestResolvedEvent(UUID eventId, UUID clinicId, UUID requestId, UUID conversationId, Outcome outcome,
                                           String doctorName, LocalDateTime start, LocalDateTime end, String reason,
                                           List<AvailableSlot> options, LocalDateTime occurredAt) {
        this(eventId, clinicId, requestId, conversationId, outcome, doctorName, start, end, reason, options, occurredAt,
                null, null, null, null);
    }

    /**
     * {@code true} solo si el evento exige cobrar un anticipo completo y accionable. Un mensaje antiguo, o un
     * {@code PAYMENT_REQUIRED} incompleto, devuelve {@code false}: nunca se crea un intent por defecto.
     */
    public boolean requiresPayment() {
        return outcome == Outcome.PAYMENT_REQUIRED && holdId != null && doctorStaffId != null
                && depositCents != null && depositCents > 0 && validUntil != null;
    }
}
