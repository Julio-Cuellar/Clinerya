package com.jclinical.agenda.domain.service;

import com.jclinical.agenda.domain.model.Appointment;
import com.jclinical.agenda.domain.model.AppointmentStatus;
import com.jclinical.agenda.domain.model.ClinicSchedule;
import com.jclinical.agenda.domain.ports.in.ManageAppointmentsUseCase.CreateAppointmentCommand;
import com.jclinical.agenda.domain.ports.out.AppointmentRepositoryPort;
import com.jclinical.agenda.domain.ports.out.PatientValidatorPort;
import com.jclinical.agenda.domain.ports.out.QuotationValidatorPort;
import com.jclinical.agenda.domain.ports.out.QuotationValidatorPort.AcceptedQuotationSnapshot;
import com.jclinical.agenda.domain.ports.out.QuotationValidatorPort.QuotationItemSnapshot;
import com.jclinical.agenda.domain.ports.out.StaffValidatorPort;
import com.jclinical.agenda.domain.ports.out.StaffValidatorPort.DoctorSnapshot;
import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.events.DomainEventRoutingKeys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AppointmentServiceTest {

    @Mock
    private AppointmentRepositoryPort appointmentRepository;
    @Mock
    private ClinicScheduleService clinicScheduleService;
    @Mock
    private PatientValidatorPort patientValidator;
    @Mock
    private StaffValidatorPort staffValidator;
    @Mock
    private QuotationValidatorPort quotationValidator;
    @Mock
    private MaterialReservationSchedulingService reservationSchedulingService;
    @Mock
    private DomainEventPublisherPort eventPublisher;

    private AppointmentService service;

    @BeforeEach
    void setUp() {
        service = new AppointmentService(
                appointmentRepository,
                clinicScheduleService,
                patientValidator,
                staffValidator,
                quotationValidator,
                reservationSchedulingService,
                eventPublisher,
                (clinicId, userId, permission) -> true
        );
    }

    @Test
    void createAppointment_attemptsMaterialReservationImmediately() {
        UUID clinicId = UUID.randomUUID();
        UUID patientId = UUID.randomUUID();
        UUID doctorId = UUID.randomUUID();
        UUID quotationId = UUID.randomUUID();
        UUID itemId = UUID.randomUUID();
        LocalDateTime start = LocalDateTime.now().plusDays(1).withHour(10).withMinute(0).withSecond(0).withNano(0);
        LocalDateTime end = start.plusMinutes(45);

        when(patientValidator.existsByIdAndClinicId(patientId, clinicId)).thenReturn(true);
        when(staffValidator.findActiveDoctor(doctorId, clinicId))
                .thenReturn(Optional.of(new DoctorSnapshot(doctorId, "Doctora Demo")));
        when(clinicScheduleService.getEffectiveDay(clinicId, start.getDayOfWeek()))
                .thenReturn(ClinicSchedule.builder()
                        .clinicId(clinicId)
                        .dayOfWeek(start.getDayOfWeek())
                        .open(true)
                        .startTime(LocalTime.of(8, 0))
                        .endTime(LocalTime.of(20, 0))
                        .build());
        when(quotationValidator.findAcceptedQuotation(quotationId, patientId, clinicId))
                .thenReturn(Optional.of(new AcceptedQuotationSnapshot(
                        quotationId, List.of(new QuotationItemSnapshot(itemId, "Endodoncia", List.of())))));
        when(appointmentRepository.findActiveByDoctorAndRange(doctorId, clinicId, start, end))
                .thenReturn(List.of());
        when(appointmentRepository.save(any(Appointment.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        Appointment created = service.createAppointment(clinicId, new CreateAppointmentCommand(
                patientId, doctorId, quotationId, itemId, start, end, "Endodoncia", null));

        assertEquals(quotationId, created.getQuotationId());
        assertEquals(itemId, created.getQuotationItemId());
        verify(reservationSchedulingService).processReservation(eq(created));
    }

    // ---------- CLINYA-94: la cita se lee con bloqueo de fila al cambiarla ----------

    private final UUID actingUserId = UUID.randomUUID();
    private final UUID lockedClinicId = UUID.randomUUID();

    private Appointment lockedAppointment(AppointmentStatus status) {
        Appointment appointment = Appointment.builder().id(UUID.randomUUID()).clinicId(lockedClinicId)
                .patientId(UUID.randomUUID()).doctorStaffId(UUID.randomUUID())
                .scheduledStart(LocalDateTime.now().plusDays(1)).scheduledEnd(LocalDateTime.now().plusDays(1).plusMinutes(30))
                .status(status).build();
        when(appointmentRepository.findByIdAndClinicIdForUpdate(appointment.getId(), lockedClinicId))
                .thenReturn(Optional.of(appointment));
        return appointment;
    }

    @ParameterizedTest
    @EnumSource(value = AppointmentStatus.class, names = {"CONFIRMED", "CANCELLED", "NO_SHOW"})
    void transitionStatus_readsTheAppointmentWithARowLockNeverWithoutIt(AppointmentStatus target) {
        Appointment appointment = lockedAppointment(AppointmentStatus.SCHEDULED);
        when(appointmentRepository.save(any(Appointment.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.transitionStatus(actingUserId, appointment.getId(), lockedClinicId, target, "motivo", actingUserId);

        InOrder order = inOrder(appointmentRepository);
        order.verify(appointmentRepository).findByIdAndClinicIdForUpdate(appointment.getId(), lockedClinicId);
        order.verify(appointmentRepository).save(appointment);
        verify(appointmentRepository, never()).findByIdAndClinicId(any(), any());
    }

    @Test
    void transitionStatus_theSecondWriterOfATerminalAppointmentIsRejectedWithoutSaving() {
        Appointment appointment = lockedAppointment(AppointmentStatus.SCHEDULED);
        when(appointmentRepository.save(any(Appointment.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.transitionStatus(actingUserId, appointment.getId(), lockedClinicId, AppointmentStatus.CANCELLED, "a", actingUserId);
        IllegalStateException second = assertThrows(IllegalStateException.class, () -> service.transitionStatus(
                actingUserId, appointment.getId(), lockedClinicId, AppointmentStatus.CANCELLED, "b", actingUserId));

        assertTrue(second.getMessage().contains("estado terminal"), second.getMessage());
        verify(appointmentRepository, times(1)).save(any(Appointment.class));
        verify(eventPublisher, times(1)).publish(eq(DomainEventRoutingKeys.APPOINTMENT_CANCELLED), any());
    }

    @Test
    void transitionStatus_aCompletedAppointmentIsNeverOverwrittenByALaterCancellation() {
        Appointment appointment = lockedAppointment(AppointmentStatus.CONFIRMED);
        when(appointmentRepository.save(any(Appointment.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.transitionStatus(actingUserId, appointment.getId(), lockedClinicId, AppointmentStatus.COMPLETED, null, null);
        assertThrows(IllegalStateException.class, () -> service.transitionStatus(
                actingUserId, appointment.getId(), lockedClinicId, AppointmentStatus.CANCELLED, "tarde", actingUserId));

        assertEquals(AppointmentStatus.COMPLETED, appointment.getStatus());
        verify(eventPublisher, never()).publish(eq(DomainEventRoutingKeys.APPOINTMENT_CANCELLED), any());
    }

    @Test
    void transitionStatus_failsClearlyWhenTheAppointmentDoesNotExist() {
        UUID missing = UUID.randomUUID();
        when(appointmentRepository.findByIdAndClinicIdForUpdate(missing, lockedClinicId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> service.transitionStatus(
                actingUserId, missing, lockedClinicId, AppointmentStatus.CONFIRMED, null, null));

        verify(appointmentRepository, never()).findByIdAndClinicId(any(), any());
        verify(appointmentRepository, never()).save(any(Appointment.class));
    }

    @Test
    void deleteAppointment_readsTheAppointmentWithARowLock() {
        Appointment appointment = lockedAppointment(AppointmentStatus.SCHEDULED);

        service.deleteAppointment(actingUserId, appointment.getId(), lockedClinicId);

        verify(appointmentRepository).findByIdAndClinicIdForUpdate(appointment.getId(), lockedClinicId);
        verify(appointmentRepository, never()).findByIdAndClinicId(any(), any());
        verify(appointmentRepository).delete(appointment);
    }

    @Test
    void deleteAppointment_aCompletedAppointmentStaysProtectedUnderTheLock() {
        Appointment appointment = lockedAppointment(AppointmentStatus.COMPLETED);

        assertThrows(IllegalStateException.class,
                () -> service.deleteAppointment(actingUserId, appointment.getId(), lockedClinicId));

        verify(appointmentRepository, never()).delete(any(Appointment.class));
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void rescheduleAppointment_readsTheAppointmentWithARowLock() {
        Appointment appointment = lockedAppointment(AppointmentStatus.SCHEDULED);
        LocalDateTime newStart = LocalDateTime.now().plusDays(3);
        when(appointmentRepository.save(any(Appointment.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.rescheduleAppointment(actingUserId, appointment.getId(), lockedClinicId, newStart, newStart.plusMinutes(30), true);

        verify(appointmentRepository).findByIdAndClinicIdForUpdate(appointment.getId(), lockedClinicId);
        verify(appointmentRepository, never()).findByIdAndClinicId(any(), any());
    }

    @Test
    void getAppointment_staysAPlainReadWithoutLocking() {
        Appointment appointment = Appointment.builder().id(UUID.randomUUID()).clinicId(lockedClinicId)
                .status(AppointmentStatus.SCHEDULED).build();
        when(appointmentRepository.findByIdAndClinicId(appointment.getId(), lockedClinicId)).thenReturn(Optional.of(appointment));

        service.getAppointment(appointment.getId(), lockedClinicId);

        verify(appointmentRepository, never()).findByIdAndClinicIdForUpdate(any(), any());
    }
}
