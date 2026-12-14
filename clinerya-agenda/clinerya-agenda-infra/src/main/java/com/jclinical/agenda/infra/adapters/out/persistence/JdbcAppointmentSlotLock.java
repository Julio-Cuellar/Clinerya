package com.jclinical.agenda.infra.adapters.out.persistence;

import com.jclinical.agenda.domain.ports.out.AppointmentSlotLock;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.UUID;

/**
 * Bloqueos consultivos transaccionales de PostgreSQL: {@code pg_advisory_xact_lock} espera a que
 * la transaccion que ya tiene la clave confirme o revierta, y se libera sola al terminar. No hay
 * tabla ni restriccion de exclusion; la clave se deriva con {@code hashtextextended} (64 bits).
 */
@Repository
public class JdbcAppointmentSlotLock implements AppointmentSlotLock {

    private static final String LOCK_SQL = "SELECT pg_advisory_xact_lock(hashtextextended(?, 0))";

    private final JdbcTemplate jdbcTemplate;

    public JdbcAppointmentSlotLock(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** Misma clave que {@code JdbcSlotHoldRepository.lockDoctorSchedule}: agendar y apartar se serializan juntos. */
    static String doctorKey(UUID clinicId, UUID doctorStaffId) {
        return "agenda-doctor:" + clinicId + ":" + doctorStaffId;
    }

    static String roomKey(UUID clinicId, UUID roomId) {
        return "agenda-room:" + clinicId + ":" + roomId;
    }

    @Override
    public void lockDoctor(UUID clinicId, UUID doctorStaffId) {
        acquire(doctorKey(clinicId, doctorStaffId));
    }

    @Override
    public void lockRoom(UUID clinicId, UUID roomId) {
        acquire(roomKey(clinicId, roomId));
    }

    private void acquire(String key) {
        jdbcTemplate.query(LOCK_SQL, resultSet -> null, key);
    }
}
