package com.jclinical.agenda.infra.adapters.out.persistence;

import com.jclinical.agenda.domain.model.Appointment;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.lang.reflect.Method;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * CLINYA-94: transitionStatus leia la cita y la guardaba sin bloqueo, asi que 8 cancelaciones
 * simultaneas respondieron 6 veces 200 y una cita COMPLETED termino CANCELLED. El adaptador debe
 * ofrecer la lectura con SELECT ... FOR UPDATE y no mezclarla con la lectura normal.
 */
class SqlAppointmentRepositoryTest {

    private final SpringDataAppointmentRepository spring = mock(SpringDataAppointmentRepository.class);
    private final AppointmentMapper mapper = mock(AppointmentMapper.class);
    private final SqlAppointmentRepository repository = new SqlAppointmentRepository(spring, mapper);

    private final UUID appointmentId = UUID.randomUUID();
    private final UUID clinicId = UUID.randomUUID();

    @Test
    void theLockedQueryTakesAPessimisticWriteLockOnTheRow() throws NoSuchMethodException {
        Method method = SpringDataAppointmentRepository.class
                .getMethod("findByIdAndClinicIdForUpdate", UUID.class, UUID.class);

        Lock lock = method.getAnnotation(Lock.class);
        assertNotNull(lock, "la consulta de transicion debe llevar @Lock");
        assertEquals(LockModeType.PESSIMISTIC_WRITE, lock.value());
        Query query = method.getAnnotation(Query.class);
        assertNotNull(query, "un nombre derivado 'ForUpdate' no existe en Spring Data: debe llevar @Query");
        assertTrue(query.value().contains("a.id = :id") && query.value().contains("a.clinicId = :clinicId"), query.value());
    }

    @Test
    void thePlainQueryStaysUnlockedForReads() throws NoSuchMethodException {
        Method method = SpringDataAppointmentRepository.class.getMethod("findByIdAndClinicId", UUID.class, UUID.class);

        assertNull(method.getAnnotation(Lock.class), "las lecturas no deben bloquear filas");
    }

    @Test
    void findByIdAndClinicIdForUpdateUsesTheLockedQueryAndMapsTheRow() {
        AppointmentEntity entity = new AppointmentEntity();
        Appointment domain = new Appointment();
        when(spring.findByIdAndClinicIdForUpdate(appointmentId, clinicId)).thenReturn(Optional.of(entity));
        when(mapper.toDomain(entity)).thenReturn(domain);

        Optional<Appointment> result = repository.findByIdAndClinicIdForUpdate(appointmentId, clinicId);

        assertEquals(Optional.of(domain), result);
        verify(spring, never()).findByIdAndClinicId(appointmentId, clinicId);
    }

    @Test
    void findByIdAndClinicIdForUpdateIsEmptyWhenTheAppointmentDoesNotExist() {
        when(spring.findByIdAndClinicIdForUpdate(appointmentId, clinicId)).thenReturn(Optional.empty());

        assertEquals(Optional.empty(), repository.findByIdAndClinicIdForUpdate(appointmentId, clinicId));
    }

    @Test
    void findByIdAndClinicIdKeepsTheUnlockedQuery() {
        AppointmentEntity entity = new AppointmentEntity();
        Appointment domain = new Appointment();
        when(spring.findByIdAndClinicId(appointmentId, clinicId)).thenReturn(Optional.of(entity));
        when(mapper.toDomain(entity)).thenReturn(domain);

        assertEquals(Optional.of(domain), repository.findByIdAndClinicId(appointmentId, clinicId));
        verify(spring, never()).findByIdAndClinicIdForUpdate(appointmentId, clinicId);
    }
}
