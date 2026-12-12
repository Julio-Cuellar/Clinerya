package com.jclinical.agenda.domain.ports.out;

import com.jclinical.agenda.domain.model.SlotHold;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SlotHoldRepositoryPort {

    /**
     * Inserta un apartado nuevo. Nunca pisa uno existente: un apartado ya guardado cambia de estado o de
     * vigencia solo por {@link #transitionStatus} y {@link #extendActive} (E13: ningun upsert revive un
     * apartado {@code RELEASED} o {@code CONSUMED}).
     */
    SlotHold save(SlotHold hold);

    /**
     * Compare-and-set del estado (I3): {@code UPDATE ... SET status = :next WHERE status = :expected}. Quien
     * llama debe tener el bloqueo del medico ({@link #lockDoctorSchedule}).
     *
     * @return {@code true} solo si actualizo exactamente una fila.
     */
    boolean transitionStatus(UUID holdId, UUID clinicId, SlotHold.Status expected, SlotHold.Status next);

    /**
     * Renueva la vigencia de un apartado {@code ACTIVE} que sigue vigente a {@code now}: deja
     * {@code expires_at = max(actual, requestedExpiresAt)} (nunca acorta) en un solo {@code UPDATE ... WHERE
     * status = 'ACTIVE' AND expires_at > now}. Todas las horas son hora civil de la clinica (I11).
     *
     * @return el apartado actualizado, o vacio si no estaba {@code ACTIVE} y vigente (no existe, otra clinica,
     *         liberado, consumido o vencido aunque la expiracion no este persistida).
     */
    Optional<SlotHold> extendActive(UUID holdId, UUID clinicId, LocalDateTime requestedExpiresAt, LocalDateTime now);

    Optional<SlotHold> findByIdAndClinicId(UUID holdId, UUID clinicId);

    /** Apartados vigentes a {@code now} del medico que se traslapan con [from, to). */
    List<SlotHold> findActiveByDoctorAndRange(UUID doctorStaffId, UUID clinicId, LocalDateTime from,
                                              LocalDateTime to, LocalDateTime now);

    /**
     * Serializa, dentro de la transaccion en curso, todo apartado o cita del medico: dos pacientes no
     * pueden apartar el mismo horario aunque confirmen en el mismo instante.
     */
    void lockDoctorSchedule(UUID clinicId, UUID doctorStaffId);
}
