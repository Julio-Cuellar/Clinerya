package com.jclinical.agenda.infra.adapters.out.persistence;

import com.jclinical.agenda.domain.ports.out.AppointmentSlotLock;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public class JdbcAppointmentSlotLock implements AppointmentSlotLock {

    private final JdbcTemplate jdbcTemplate;

    public JdbcAppointmentSlotLock(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    static String doctorKey(UUID clinicId, UUID doctorStaffId) {
        return null;
    }

    static String roomKey(UUID clinicId, UUID roomId) {
        return null;
    }

    @Override
    public void lockDoctor(UUID clinicId, UUID doctorStaffId) {
        // pendiente
    }

    @Override
    public void lockRoom(UUID clinicId, UUID roomId) {
        // pendiente
    }
}
