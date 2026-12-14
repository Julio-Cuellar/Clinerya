package com.jclinical.agenda.domain.service;

import com.jclinical.agenda.domain.model.Appointment;
import com.jclinical.agenda.domain.model.AppointmentStatus;
import com.jclinical.agenda.domain.ports.out.AppointmentRepositoryPort;
import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.events.DomainEventRoutingKeys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * CLINYA-90: DELETE borraba fisicamente una cita COMPLETED (con su historial clinico y de cobro) y
 * transitionStatus aceptaba SCHEDULED -> COMPLETED. Una cita atendida solo se conserva; borrar
 * una que no se atendio sigue permitido.
 */
class AppointmentAttendedProtectionTest {

    private final UUID clinicId = UUID.randomUUID();
    private final UUID appointmentId = UUID.randomUUID();

    private final AppointmentRepositoryPort appointments = mock(AppointmentRepositoryPort.class);
    private final DomainEventPublisherPort events = mock(DomainEventPublisherPort.class);
    private final MaterialReservationSchedulingService materials = mock(MaterialReservationSchedulingService.class);

    private AppointmentService service;

    @BeforeEach
    void setUp() {
        service = new AppointmentService(appointments, mock(ClinicScheduleService.class), null, null, null, materials,
                events, (clinic, user, permission) -> true);
    }

    private Appointment given(AppointmentStatus status) {
        Appointment appointment = Appointment.builder().id(appointmentId).clinicId(clinicId).patientId(UUID.randomUUID())
                .doctorStaffId(UUID.randomUUID()).scheduledStart(LocalDateTime.now().plusDays(1))
                .scheduledEnd(LocalDateTime.now().plusDays(1).plusMinutes(30)).status(status).build();
        when(appointments.findByIdAndClinicIdForUpdate(appointmentId, clinicId)).thenReturn(Optional.of(appointment));
        when(appointments.save(any(Appointment.class))).thenAnswer(invocation -> invocation.getArgument(0));
        return appointment;
    }

    @Test
    void anAttendedAppointmentCannotBeDeleted() {
        Appointment completed = given(AppointmentStatus.COMPLETED);

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> service.deleteAppointment(UUID.randomUUID(), appointmentId, clinicId));

        assertTrue(error.getMessage().contains("atendida"), error.getMessage());
        verify(appointments, never()).delete(completed);
        verifyNoInteractions(events);
    }

    @ParameterizedTest
    @EnumSource(value = AppointmentStatus.class, names = {"SCHEDULED", "CONFIRMED", "CANCELLED", "NO_SHOW"})
    void anUnattendedAppointmentCanStillBeDeleted(AppointmentStatus status) {
        Appointment appointment = given(status);

        service.deleteAppointment(UUID.randomUUID(), appointmentId, clinicId);

        verify(appointments).delete(appointment);
        verify(events).publish(eq(DomainEventRoutingKeys.APPOINTMENT_DELETED), any());
    }

    @Test
    void theInternalDeletePathDoesNotBypassTheAttendedRule() {
        Appointment completed = given(AppointmentStatus.COMPLETED);

        assertThrows(IllegalStateException.class, () -> service.deleteAppointment(null, appointmentId, clinicId));

        verify(appointments, never()).delete(completed);
    }

    @Test
    void completingAScheduledAppointmentIsRejectedWithoutSavingNorPublishing() {
        Appointment scheduled = given(AppointmentStatus.SCHEDULED);
        scheduled.setMaterialsReserved(true);

        assertThrows(IllegalStateException.class, () -> service.transitionStatus(
                UUID.randomUUID(), appointmentId, clinicId, AppointmentStatus.COMPLETED, null, null));

        assertEquals(AppointmentStatus.SCHEDULED, scheduled.getStatus());
        assertTrue(scheduled.isMaterialsReserved(), "no se liberan materiales si la transicion se rechaza");
        verify(appointments, never()).save(any(Appointment.class));
        verifyNoInteractions(events);
    }

    @Test
    void confirmingAndThenCompletingIsTheValidFlow() {
        Appointment appointment = given(AppointmentStatus.SCHEDULED);
        UUID actor = UUID.randomUUID();

        service.transitionStatus(actor, appointmentId, clinicId, AppointmentStatus.CONFIRMED, null, null);
        service.transitionStatus(actor, appointmentId, clinicId, AppointmentStatus.COMPLETED, null, null);

        assertEquals(AppointmentStatus.COMPLETED, appointment.getStatus());
    }
}
