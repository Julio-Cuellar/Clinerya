package com.jclinical.automation.domain.ports.out;

import com.jclinical.automation.domain.ports.out.AppointmentRequestPort.SlotNoLongerAvailableException;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

/** Apartados y citas en la agenda. La automatizacion nunca escribe la agenda por otra via. */
public interface SlotBookingPort {

    /**
     * Aparta el cupo por {@code holdMinutes}.
     *
     * @return el id del apartado y su vigencia como instante UTC (I11); {@code expiresAt} es la cota de pago
     *         ({@code validUntil}) si la solicitud pasa a esperar el anticipo.
     * @throws SlotNoLongerAvailableException si el cupo ya no se puede apartar.
     */
    HoldInfo hold(UUID clinicId, UUID doctorStaffId, LocalDateTime start, LocalDateTime end, UUID reference, int holdMinutes);

    /**
     * Renueva un apartado vigente hasta {@code requestedExpiresAt} (instante UTC): compare-and-set desde ACTIVE
     * bajo el bloqueo del medico; nunca acorta (E13) y rechaza un apartado vencido, liberado o consumido (I12).
     *
     * @return la vigencia resultante, que puede ser mayor que la pedida si el apartado ya duraba mas.
     * @throws SlotNoLongerAvailableException si el apartado ya no se puede renovar («la solicitud vencio»).
     */
    HoldInfo renew(UUID clinicId, UUID holdId, Instant requestedExpiresAt);

    /**
     * Toma, dentro de la transaccion en curso, el bloqueo de agenda del medico. Quien va a mutar una solicitud
     * y su apartado lo pide primero para respetar el orden global del plan (§6.1): medico, apartado,
     * solicitud. Reentrante dentro de la misma transaccion.
     */
    void lockSchedule(UUID clinicId, UUID doctorStaffId);

    /** Apartado creado o renovado: id y vigencia en UTC. */
    record HoldInfo(UUID holdId, Instant expiresAt) {}

    void release(UUID clinicId, UUID holdId);

    /**
     * Convierte el apartado en cita.
     *
     * @return id de la cita.
     * @throws SlotNoLongerAvailableException con el motivo de la agenda si no se pudo.
     */
    UUID book(UUID clinicId, UUID holdId, UUID patientId, String reason);

    /** Agenda el apartado como cita de un servicio del catalogo (la cita copia su precio). */
    default UUID book(UUID clinicId, UUID holdId, UUID patientId, String reason, UUID serviceId) {
        return book(clinicId, holdId, patientId, reason);
    }

    /**
     * Reserva el apartado de un pago ya confirmado (A5, E8) devolviendo un <b>resultado tipado</b>: un rechazo de
     * negocio no lanza ni marca la transaccion para rollback, de modo que el inbox, el CAS de la solicitud y el outbox
     * de {@code booking.failed} si hacen commit. Solo los errores tecnicos propagan (y revierten todo).
     * <p>
     * Por omision delega en {@link #book(UUID, UUID, UUID, String, UUID)} y traduce toda negativa de la agenda a
     * {@link PaidBookingRejection#HOLD_UNAVAILABLE}. Cuando la agenda ofrezca un {@code bookPaidHold} propio (acepta un
     * apartado ACTIVE vencido si no hay choque y el inicio sigue en el futuro) el adaptador lo sustituye.
     */
    default PaidBooking bookPaidHold(UUID clinicId, UUID holdId, UUID patientId, String reason, UUID serviceId) {
        try {
            return PaidBooking.booked(book(clinicId, holdId, patientId, reason, serviceId));
        } catch (SlotNoLongerAvailableException refused) {
            return PaidBooking.rejected(PaidBookingRejection.HOLD_UNAVAILABLE);
        }
    }

    /** Motivo de negocio por el que un pago confirmado no pudo agendarse (nombres = {@code reason} de booking.failed). */
    enum PaidBookingRejection { SLOT_TAKEN, START_IN_PAST, DOCTOR_INACTIVE, HOLD_RELEASED, HOLD_UNAVAILABLE }

    /** Resultado de {@link #bookPaidHold}: la cita creada o el motivo del rechazo (exactamente uno). */
    record PaidBooking(UUID appointmentId, PaidBookingRejection rejection) {
        public static PaidBooking booked(UUID appointmentId) {
            return new PaidBooking(java.util.Objects.requireNonNull(appointmentId), null);
        }

        public static PaidBooking rejected(PaidBookingRejection rejection) {
            return new PaidBooking(null, java.util.Objects.requireNonNull(rejection));
        }

        public boolean isBooked() {
            return appointmentId != null;
        }
    }

    /** Miembro del personal que corresponde al usuario de Clinerya en la clinica. */
    Optional<UUID> doctorStaffIdOfUser(UUID clinicId, UUID userId);
}
