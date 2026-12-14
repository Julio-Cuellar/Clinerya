package com.jclinical.automation.domain.ports.out;

import java.time.LocalDateTime;
import java.util.UUID;

public interface AppointmentRequestPort {

    /**
     * Aparta el cupo y deja la solicitud en manos del medico. Nunca crea la cita: eso solo ocurre
     * cuando el medico la aprueba.
     *
     * @throws SlotNoLongerAvailableException si el cupo se ocupo mientras el paciente elegia.
     */
    UUID submit(NewAppointmentRequest request);

    /**
     * El paciente eligio una de las opciones que propuso el medico: se agenda directo (el medico ya
     * la aprobo al proponerla) y se liberan las demas.
     *
     * @return id de la cita.
     * @throws SlotNoLongerAvailableException si la agenda ya no la acepta.
     */
    UUID chooseOption(UUID clinicId, UUID requestId, LocalDateTime start, LocalDateTime end);

    /**
     * Como {@link #chooseOption} pero informa si la politica exige anticipo (C-3): en ese caso no se agenda,
     * la solicitud pasa a AWAITING_PAYMENT con el apartado elegido renovado y se emite
     * {@code request.resolved(PAYMENT_REQUIRED)}. Sin anticipo agenda directo, igual que {@code chooseOption}.
     *
     * @throws SlotNoLongerAvailableException si la opcion ya no se puede agendar ni renovar (apartado vencido).
     */
    default ChoiceResult choose(UUID clinicId, UUID requestId, LocalDateTime start, LocalDateTime end) {
        return ChoiceResult.booked(chooseOption(clinicId, requestId, start, end));
    }

    /** Ninguna opcion le sirve al paciente: se liberan todas. */
    void declineOptions(UUID clinicId, UUID requestId);

    /**
     * Resultado de elegir una opcion: la cita ya existe ({@code appointmentId}) o el anticipo esta pendiente
     * ({@code paymentRequired}, sin cita: la confirmacion llega con el pago).
     */
    record ChoiceResult(UUID appointmentId, boolean paymentRequired) {
        public static ChoiceResult booked(UUID appointmentId) {
            return new ChoiceResult(appointmentId, false);
        }

        public static ChoiceResult pendingPayment() {
            return new ChoiceResult(null, true);
        }
    }

    record NewAppointmentRequest(
            UUID clinicId,
            UUID conversationId,
            UUID patientId,
            UUID doctorStaffId,
            LocalDateTime start,
            LocalDateTime end,
            String patientPhone,
            String patientName,
            String doctorName,
            /** La cita que esta solicitud reemplaza (reprogramar); se cancela cuando el medico aprueba. */
            UUID replacesAppointmentId,
            /** Servicio del catalogo de la cita (opcional); al aprobarse, la cita copia su precio. */
            UUID serviceId
    ) {
        public NewAppointmentRequest(UUID clinicId, UUID conversationId, UUID patientId, UUID doctorStaffId,
                                     LocalDateTime start, LocalDateTime end, String patientPhone, String patientName,
                                     String doctorName) {
            this(clinicId, conversationId, patientId, doctorStaffId, start, end, patientPhone, patientName, doctorName, null,
                    null);
        }

        public NewAppointmentRequest(UUID clinicId, UUID conversationId, UUID patientId, UUID doctorStaffId,
                                     LocalDateTime start, LocalDateTime end, String patientPhone, String patientName,
                                     String doctorName, UUID replacesAppointmentId) {
            this(clinicId, conversationId, patientId, doctorStaffId, start, end, patientPhone, patientName, doctorName,
                    replacesAppointmentId, null);
        }
    }

    class SlotNoLongerAvailableException extends RuntimeException {
        public SlotNoLongerAvailableException() {
            super("El horario elegido ya no esta disponible.");
        }

        public SlotNoLongerAvailableException(String message) {
            super(message);
        }
    }
}
