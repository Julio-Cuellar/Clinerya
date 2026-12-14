package com.jclinical.agenda.infra.adapters.out.persistence;

import com.jclinical.agenda.infra.adapters.out.onlinebooking.JdbcSlotHoldRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * CLINYA-87: el bloqueo es un pg_advisory_xact_lock (vive lo que la transaccion). Aqui se prueba, sin
 * base de datos, la sentencia y la clave; la serializacion real se valido contra PostgreSQL.
 */
class JdbcAppointmentSlotLockTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final JdbcAppointmentSlotLock lock = new JdbcAppointmentSlotLock(jdbc);
    private final UUID clinicId = UUID.randomUUID();
    private final UUID id = UUID.randomUUID();

    @Test
    void lockDoctorTakesATransactionScopedAdvisoryLock() {
        lock.lockDoctor(clinicId, id);

        assertEquals("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", sqlRun());
        assertEquals("agenda-doctor:" + clinicId + ":" + id, keyRun());
    }

    @Test
    void lockRoomTakesATransactionScopedAdvisoryLock() {
        lock.lockRoom(clinicId, id);

        assertEquals("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", sqlRun());
        assertEquals("agenda-room:" + clinicId + ":" + id, keyRun());
    }

    @Test
    void doctorAndRoomKeysNeverCollideEvenWithTheSameId() {
        assertNotEquals(JdbcAppointmentSlotLock.doctorKey(clinicId, id), JdbcAppointmentSlotLock.roomKey(clinicId, id));
    }

    @Test
    void doctorKeyIsTheSameOneUsedByOnlineBookingHolds() {
        JdbcTemplate holdsJdbc = mock(JdbcTemplate.class);
        new JdbcSlotHoldRepository(holdsJdbc).lockDoctorSchedule(clinicId, id);
        ArgumentCaptor<Object> holdKey = ArgumentCaptor.forClass(Object.class);
        verify(holdsJdbc).query(anyString(), any(ResultSetExtractor.class), holdKey.capture());

        assertEquals(holdKey.getValue(), JdbcAppointmentSlotLock.doctorKey(clinicId, id),
                "agendar y apartar cupos deben serializarse sobre la misma clave del doctor");
    }

    private String sqlRun() {
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(ResultSetExtractor.class), any(Object[].class));
        return sql.getValue();
    }

    private String keyRun() {
        ArgumentCaptor<Object> key = ArgumentCaptor.forClass(Object.class);
        verify(jdbc).query(anyString(), any(ResultSetExtractor.class), key.capture());
        assertTrue(key.getValue() instanceof String);
        return (String) key.getValue();
    }
}
