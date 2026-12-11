package com.jclinical.agenda.infra.config;

import com.jclinical.agenda.domain.model.Appointment;
import com.jclinical.agenda.domain.model.ClinicSchedule;
import com.jclinical.agenda.domain.ports.in.ManageAppointmentsUseCase.CreateAppointmentCommand;
import com.jclinical.agenda.domain.ports.out.AppointmentRepositoryPort;
import com.jclinical.agenda.domain.ports.out.AppointmentSlotLock;
import com.jclinical.agenda.domain.ports.out.PatientValidatorPort;
import com.jclinical.agenda.domain.ports.out.QuotationValidatorPort;
import com.jclinical.agenda.domain.ports.out.RoomBlockRepositoryPort;
import com.jclinical.agenda.domain.ports.out.RoomValidatorPort;
import com.jclinical.agenda.domain.ports.out.ServiceCatalogPort;
import com.jclinical.agenda.domain.ports.out.SlotHoldRepositoryPort;
import com.jclinical.agenda.domain.ports.out.StaffValidatorPort;
import com.jclinical.agenda.domain.ports.out.StaffValidatorPort.DoctorSnapshot;
import com.jclinical.agenda.domain.service.AppointmentService;
import com.jclinical.agenda.domain.service.ClinicScheduleService;
import com.jclinical.agenda.domain.service.MaterialReservationSchedulingService;
import com.jclinical.core.events.DomainEventPublisherPort;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** CLINYA-87: el bean de la agenda debe llegar al servicio con el bloqueo por doctor y consultorio. */
class AgendaDomainConfigSlotLockTest {

    @Test
    void theAppointmentServiceBeanIsWiredWithTheSlotLock() {
        UUID clinicId = UUID.randomUUID();
        UUID doctorId = UUID.randomUUID();
        UUID roomId = UUID.randomUUID();
        AppointmentRepositoryPort appointments = mock(AppointmentRepositoryPort.class);
        ClinicScheduleService schedule = mock(ClinicScheduleService.class);
        StaffValidatorPort staff = mock(StaffValidatorPort.class);
        RoomValidatorPort rooms = mock(RoomValidatorPort.class);
        AppointmentSlotLock slotLock = mock(AppointmentSlotLock.class);
        when(staff.findActiveDoctor(doctorId, clinicId)).thenReturn(Optional.of(new DoctorSnapshot(doctorId, "Dra. B")));
        when(rooms.findActiveRoom(roomId, clinicId)).thenReturn(Optional.of(new RoomValidatorPort.RoomSnapshot(roomId, clinicId, "S1")));
        when(schedule.getEffectiveDay(any(), any())).thenAnswer(invocation -> ClinicSchedule.builder()
                .clinicId(clinicId).dayOfWeek(invocation.getArgument(1)).open(true)
                .startTime(LocalTime.of(8, 0)).endTime(LocalTime.of(20, 0)).build());
        when(appointments.findActiveByDoctorAndRange(any(), any(), any(), any())).thenReturn(List.of());
        when(appointments.save(any(Appointment.class))).thenAnswer(invocation -> invocation.getArgument(0));

        AppointmentService service = new AgendaDomainConfig().appointmentService(appointments, schedule,
                mock(PatientValidatorPort.class), staff, mock(QuotationValidatorPort.class),
                mock(MaterialReservationSchedulingService.class), mock(DomainEventPublisherPort.class),
                mock(RoomBlockRepositoryPort.class), rooms, (clinic, user, permission) -> true,
                mock(SlotHoldRepositoryPort.class), mock(ServiceCatalogPort.class), slotLock);

        LocalDateTime start = LocalDateTime.now().plusDays(2).withHour(10).withMinute(0).withSecond(0).withNano(0);
        service.createAppointment(clinicId, new CreateAppointmentCommand(null, doctorId, roomId, null, null, List.of(),
                start, start.plusMinutes(30), "Revision", null, false));

        InOrder order = inOrder(slotLock);
        order.verify(slotLock).lockDoctor(clinicId, doctorId);
        order.verify(slotLock).lockRoom(clinicId, roomId);
    }
}
