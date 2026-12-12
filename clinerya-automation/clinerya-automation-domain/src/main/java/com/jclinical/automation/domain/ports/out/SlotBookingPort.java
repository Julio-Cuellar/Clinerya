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

    /** Miembro del personal que corresponde al usuario de Clinerya en la clinica. */
    Optional<UUID> doctorStaffIdOfUser(UUID clinicId, UUID userId);
}
