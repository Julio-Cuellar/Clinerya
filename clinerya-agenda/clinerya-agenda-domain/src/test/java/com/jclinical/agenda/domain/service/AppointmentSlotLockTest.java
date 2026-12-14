package com.jclinical.agenda.domain.service;

import com.jclinical.agenda.domain.model.Appointment;
import com.jclinical.agenda.domain.model.AppointmentStatus;
import com.jclinical.agenda.domain.model.ClinicSchedule;
import com.jclinical.agenda.domain.ports.in.ManageAppointmentsUseCase.CreateAppointmentCommand;
import com.jclinical.agenda.domain.ports.in.ManageAppointmentsUseCase.CreateAppointmentSeriesCommand;
import com.jclinical.agenda.domain.ports.in.ManageAppointmentsUseCase.RecurrenceFrequency;
import com.jclinical.agenda.domain.ports.out.AppointmentRepositoryPort;
import com.jclinical.agenda.domain.ports.out.AppointmentSlotLock;
import com.jclinical.agenda.domain.ports.out.PatientValidatorPort;
import com.jclinical.agenda.domain.ports.out.QuotationValidatorPort;
import com.jclinical.agenda.domain.ports.out.RoomBlockRepositoryPort;
import com.jclinical.agenda.domain.ports.out.RoomValidatorPort;
import com.jclinical.agenda.domain.ports.out.StaffValidatorPort;
import com.jclinical.agenda.domain.ports.out.StaffValidatorPort.DoctorSnapshot;
import com.jclinical.core.events.DomainEventPublisherPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * CLINYA-87: verificar el solape y luego insertar no es atomico, asi que 20 reservas simultaneas
 * del mismo doctor y horario crearon 7 citas. La agenda debe pedir el bloqueo (doctor y luego
 * consultorio) ANTES de comprobar los solapes, tanto al agendar como al reprogramar.
 */
class AppointmentSlotLockTest {

    private final UUID clinicId = UUID.randomUUID();
    private final UUID doctorId = UUID.randomUUID();
    private final UUID roomId = UUID.randomUUID();
    private final UUID patientId = UUID.randomUUID();
    private final LocalDateTime start = LocalDateTime.now().plusDays(2).withHour(10).withMinute(0).withSecond(0).withNano(0);
    private final LocalDateTime end = start.plusMinutes(30);

    /** Bitacora compartida: el orden de las llamadas es lo que se prueba. */
    private final List<String> calls = new ArrayList<>();

    private final AppointmentRepositoryPort appointments = mock(AppointmentRepositoryPort.class);
    private final ClinicScheduleService schedule = mock(ClinicScheduleService.class);
    private final PatientValidatorPort patients = mock(PatientValidatorPort.class);
    private final StaffValidatorPort staff = mock(StaffValidatorPort.class);
    private final RoomValidatorPort rooms = mock(RoomValidatorPort.class);
    private final RoomBlockRepositoryPort roomBlocks = mock(RoomBlockRepositoryPort.class);

    private final AppointmentSlotLock lock = new AppointmentSlotLock() {
        @Override
        public void lockDoctor(UUID lockClinicId, UUID lockDoctorId) {
            assertEquals(clinicId, lockClinicId);
            calls.add("lockDoctor:" + lockDoctorId);
        }

        @Override
        public void lockRoom(UUID lockClinicId, UUID lockRoomId) {
            assertEquals(clinicId, lockClinicId);
            calls.add("lockRoom:" + lockRoomId);
        }
    };

    private AppointmentService service;

    @BeforeEach
    void setUp() {
        service = new AppointmentService(appointments, schedule, patients, staff, mock(QuotationValidatorPort.class),
                mock(MaterialReservationSchedulingService.class), mock(DomainEventPublisherPort.class),
                roomBlocks, rooms, (clinic, user, permission) -> true, null, lock);
        when(patients.existsByIdAndClinicId(patientId, clinicId)).thenReturn(true);
        when(staff.findActiveDoctor(doctorId, clinicId)).thenReturn(Optional.of(new DoctorSnapshot(doctorId, "Dra. B")));
        when(rooms.findActiveRoom(roomId, clinicId)).thenReturn(Optional.of(new RoomValidatorPort.RoomSnapshot(roomId, clinicId, "Sillon 1")));
        when(schedule.getEffectiveDay(any(), any())).thenAnswer(invocation -> ClinicSchedule.builder()
                .clinicId(clinicId).dayOfWeek(invocation.getArgument(1)).open(true)
                .startTime(LocalTime.of(8, 0)).endTime(LocalTime.of(20, 0)).build());
        when(appointments.findActiveByDoctorAndRange(any(), any(), any(), any())).thenAnswer(invocation -> {
            calls.add("checkDoctorOverlap");
            return List.of();
        });
        when(appointments.existsOverlappingAppointmentByRoom(any(), any(), any(), any(), any())).thenAnswer(invocation -> {
            calls.add("checkRoomOverlap");
            return false;
        });
        when(appointments.save(any(Appointment.class))).thenAnswer(invocation -> {
            calls.add("save");
            return invocation.getArgument(0);
        });
    }

    /** La fila de la cita se bloquea ANTES que el doctor y el consultorio (CLINYA-94). */
    private void givenRowLock(Appointment existing) {
        when(appointments.findByIdAndClinicIdForUpdate(existing.getId(), clinicId)).thenAnswer(invocation -> {
            calls.add("lockAppointment");
            return Optional.of(existing);
        });
    }

    @Test
    void createAppointmentLocksDoctorThenRoomBeforeCheckingOverlaps() {
        service.createAppointment(clinicId, command(roomId, false));

        assertEquals(List.of("lockDoctor:" + doctorId, "lockRoom:" + roomId, "checkDoctorOverlap", "checkRoomOverlap", "save"),
                calls);
    }

    @Test
    void createAppointmentWithoutRoomOnlyLocksTheDoctor() {
        service.createAppointment(clinicId, command(null, false));

        assertEquals(List.of("lockDoctor:" + doctorId, "checkDoctorOverlap", "save"), calls);
    }

    @Test
    void externalImportsSkipOverlapChecksAndTheLock() {
        service.createAppointment(clinicId, command(roomId, true));

        assertEquals(List.of("save"), calls);
    }

    @Test
    void rescheduleLocksDoctorThenRoomBeforeCheckingOverlaps() {
        Appointment existing = existing(roomId);
        givenRowLock(existing);

        service.rescheduleAppointment(existing.getId(), clinicId, start, end);

        assertEquals(List.of("lockAppointment", "lockDoctor:" + doctorId, "lockRoom:" + roomId, "checkDoctorOverlap",
                "checkRoomOverlap", "save"), calls);
    }

    @Test
    void rescheduleWithoutRoomOnlyLocksTheDoctor() {
        Appointment existing = existing(null);
        givenRowLock(existing);

        service.rescheduleAppointment(existing.getId(), clinicId, start, end);

        assertEquals(List.of("lockAppointment", "lockDoctor:" + doctorId, "checkDoctorOverlap", "save"), calls);
    }

    @Test
    void everyAppointmentOfASeriesTakesTheLocksBeforeItsChecks() {
        service.createAppointmentSeries(null, clinicId, new CreateAppointmentSeriesCommand(
                patientId, doctorId, roomId, null, null, List.of(), start, end,
                RecurrenceFrequency.DAILY, 2, "Revision", null));

        List<String> perAppointment = List.of("lockDoctor:" + doctorId, "lockRoom:" + roomId,
                "checkDoctorOverlap", "checkRoomOverlap", "save", "save");
        List<String> expected = new ArrayList<>(perAppointment);
        expected.addAll(perAppointment);
        // cada cita guarda al crearse y otra vez al asignarle el id de la serie
        assertEquals(expected, calls);
    }

    @Test
    void ifTheLockCannotBeTakenNothingIsCheckedNorSaved() {
        AppointmentSlotLock failing = new AppointmentSlotLock() {
            @Override
            public void lockDoctor(UUID lockClinicId, UUID lockDoctorId) {
                throw new IllegalStateException("sin bloqueo");
            }

            @Override
            public void lockRoom(UUID lockClinicId, UUID lockRoomId) {
                throw new IllegalStateException("sin bloqueo");
            }
        };
        AppointmentService failingService = new AppointmentService(appointments, schedule, patients, staff,
                mock(QuotationValidatorPort.class), mock(MaterialReservationSchedulingService.class),
                mock(DomainEventPublisherPort.class), roomBlocks, rooms, (clinic, user, permission) -> true, null, failing);

        assertThrows(IllegalStateException.class, () -> failingService.createAppointment(clinicId, command(roomId, false)));

        verify(appointments, never()).findActiveByDoctorAndRange(any(), any(), any(), any());
        verify(appointments, never()).save(any(Appointment.class));
    }

    private CreateAppointmentCommand command(UUID room, boolean externalImport) {
        return new CreateAppointmentCommand(patientId, doctorId, room, null, null, List.of(), start, end, "Revision", null,
                externalImport);
    }

    private Appointment existing(UUID room) {
        return Appointment.builder().id(UUID.randomUUID()).clinicId(clinicId).patientId(patientId).doctorStaffId(doctorId)
                .roomId(room).scheduledStart(start.plusDays(1)).scheduledEnd(start.plusDays(1).plusMinutes(30))
                .status(AppointmentStatus.SCHEDULED).build();
    }
}
