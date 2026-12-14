package com.jclinical.agenda.domain.ports.out;

import java.util.UUID;

/**
 * Exclusion mutua por doctor y por consultorio para quien va a agendar o reprogramar una cita.
 * Verificar el solape y luego insertar no es atomico: dos peticiones simultaneas ven la agenda libre
 * y ambas guardan. Quien llama debe pedir primero el bloqueo y despues verificar el solape; el
 * bloqueo dura lo que la transaccion en curso (se libera solo al confirmar o revertir).
 * <p>
 * Orden obligatorio para evitar interbloqueos: primero el doctor y luego el consultorio.
 */
public interface AppointmentSlotLock {

    /** Bloquea la agenda del doctor; comparte clave con el apartado de cupos en linea. */
    void lockDoctor(UUID clinicId, UUID doctorStaffId);

    /** Bloquea la agenda del consultorio o sillon. */
    void lockRoom(UUID clinicId, UUID roomId);
}
