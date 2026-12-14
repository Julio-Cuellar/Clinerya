package com.jclinical.agenda.domain.service;

import com.jclinical.agenda.domain.model.Appointment;
import com.jclinical.agenda.domain.model.AppointmentStatus;
import com.jclinical.agenda.domain.model.ClinicSchedule;
import com.jclinical.agenda.domain.ports.in.ManageAppointmentsUseCase.CreateAppointmentCommand;
import com.jclinical.agenda.domain.ports.in.ManageAppointmentsUseCase.CreateAppointmentSeriesCommand;
import com.jclinical.agenda.domain.ports.in.ManageAppointmentsUseCase.RecurrenceFrequency;
import com.jclinical.agenda.domain.ports.out.AppointmentRepositoryPort;
import com.jclinical.agenda.domain.ports.out.PatientValidatorPort;
import com.jclinical.agenda.domain.ports.out.QuotationValidatorPort;
import com.jclinical.agenda.domain.ports.out.QuotationValidatorPort.AcceptedQuotationSnapshot;
import com.jclinical.agenda.domain.ports.out.QuotationValidatorPort.QuotationItemSnapshot;
import com.jclinical.agenda.domain.ports.out.RoomBlockRepositoryPort;
import com.jclinical.agenda.domain.ports.out.RoomValidatorPort;
import com.jclinical.agenda.domain.ports.out.RoomValidatorPort.RoomSnapshot;
import com.jclinical.agenda.domain.ports.out.StaffValidatorPort;
import com.jclinical.agenda.domain.ports.out.StaffValidatorPort.DoctorSnapshot;
import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.core.security.StaffPermission;
import com.jclinical.core.security.StaffPermissionCheckerPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.TemporalAdjusters;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AppointmentServiceOperationsTest {

    @Mock private AppointmentRepositoryPort appointmentRepository;
    @Mock private ClinicScheduleService clinicScheduleService;
    @Mock private PatientValidatorPort patientValidator;
    @Mock private StaffValidatorPort staffValidator;
    @Mock private QuotationValidatorPort quotationValidator;
    @Mock private MaterialReservationSchedulingService reservationService;
    @Mock private DomainEventPublisherPort eventPublisher;
    @Mock private RoomBlockRepositoryPort roomBlockRepository;
    @Mock private RoomValidatorPort roomValidator;
    @Mock private StaffPermissionCheckerPort permissionChecker;

    private AppointmentService service;

    private final UUID clinicId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final UUID patientId = UUID.randomUUID();
    private final UUID doctorId = UUID.randomUUID();
    private final UUID roomId = UUID.randomUUID();
    private final UUID appointmentId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = new AppointmentService(appointmentRepository, clinicScheduleService, patientValidator,
                staffValidator, quotationValidator, reservationService, eventPublisher, roomBlockRepository,
                roomValidator, permissionChecker);
    }

    // ---------- helpers ----------

    /** Un lunes futuro a la hora indicada, mas semanas opcionales. */
    private LocalDateTime nextMonday(int hour, int extraWeeks) {
        return LocalDate.now().with(TemporalAdjusters.next(DayOfWeek.MONDAY)).plusWeeks(extraWeeks)
                .atTime(hour, 0);
    }

    private void allow(StaffPermission permission) {
        when(permissionChecker.hasPermission(clinicId, userId, permission)).thenReturn(true);
    }

    private void givenOpenSchedule() {
        when(clinicScheduleService.getEffectiveDay(eq(clinicId), any(DayOfWeek.class)))
                .thenAnswer(inv -> ClinicSchedule.defaultFor(clinicId, DayOfWeek.MONDAY));
    }

    private void givenDoctor() {
        when(staffValidator.findActiveDoctor(doctorId, clinicId))
                .thenReturn(Optional.of(new DoctorSnapshot(doctorId, "Dr. Perez")));
    }

    private void givenSave() {
        when(appointmentRepository.save(any(Appointment.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private void givenValidCreationContext() {
        givenOpenSchedule();
        givenDoctor();
        givenSave();
    }

    private CreateAppointmentCommand command(UUID patient, UUID room, UUID quotation, UUID legacyItem,
                                             List<UUID> items, LocalDateTime start, LocalDateTime end, boolean external) {
        return new CreateAppointmentCommand(patient, doctorId, room, quotation, legacyItem, items,
                start, end, "Consulta", "notas", external);
    }

    private CreateAppointmentCommand simple(LocalDateTime start) {
        return command(patientId, null, null, null, null, start, start.plusHours(1), false);
    }

    private Appointment appointment(AppointmentStatus status) {
        return Appointment.builder().id(appointmentId).clinicId(clinicId).patientId(patientId)
                .doctorStaffId(doctorId).scheduledStart(nextMonday(10, 0)).scheduledEnd(nextMonday(11, 0))
                .status(status).build();
    }

    private void givenAppointment(Appointment appointment) {
        when(appointmentRepository.findByIdAndClinicId(appointmentId, clinicId)).thenReturn(Optional.of(appointment));
    }

    /** Reprogramar, cambiar de estado y eliminar leen la cita con bloqueo de fila (CLINYA-94). */
    private void givenLockedAppointment(Appointment appointment) {
        when(appointmentRepository.findByIdAndClinicIdForUpdate(appointmentId, clinicId)).thenReturn(Optional.of(appointment));
    }

    // ---------- createAppointment: permisos y entidades ----------

    @Test
    void createRejectsUserWithoutCreatePermission() {
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.CREATE_APPOINTMENTS)).thenReturn(false);

        assertThrows(ClinicAccessDeniedException.class,
                () -> service.createAppointment(userId, clinicId, simple(nextMonday(10, 0))));

        verifyNoInteractions(appointmentRepository, eventPublisher);
    }

    @Test
    void internalCallWithoutActingUserSkipsPermissionCheck() {
        givenValidCreationContext();
        when(patientValidator.existsByIdAndClinicId(patientId, clinicId)).thenReturn(true);

        Appointment created = service.createAppointment(clinicId, simple(nextMonday(10, 0)));

        assertEquals(AppointmentStatus.SCHEDULED, created.getStatus());
        verifyNoInteractions(permissionChecker);
    }

    @Test
    void createRejectsPatientOutsideClinic() {
        allow(StaffPermission.CREATE_APPOINTMENTS);
        when(patientValidator.existsByIdAndClinicId(patientId, clinicId)).thenReturn(false);

        assertThrows(IllegalArgumentException.class,
                () -> service.createAppointment(userId, clinicId, simple(nextMonday(10, 0))));
    }

    @Test
    void createRejectsQuotationWithoutPatient() {
        allow(StaffPermission.CREATE_APPOINTMENTS);

        assertThrows(IllegalArgumentException.class, () -> service.createAppointment(userId, clinicId,
                command(null, null, UUID.randomUUID(), null, null, nextMonday(10, 0), nextMonday(11, 0), false)));
        assertThrows(IllegalArgumentException.class, () -> service.createAppointment(userId, clinicId,
                command(null, null, null, UUID.randomUUID(), null, nextMonday(10, 0), nextMonday(11, 0), false)));
    }

    @Test
    void createRejectsInactiveDoctor() {
        allow(StaffPermission.CREATE_APPOINTMENTS);
        when(patientValidator.existsByIdAndClinicId(patientId, clinicId)).thenReturn(true);
        when(staffValidator.findActiveDoctor(doctorId, clinicId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class,
                () -> service.createAppointment(userId, clinicId, simple(nextMonday(10, 0))));
    }

    // ---------- createAppointment: horarios ----------

    private void givenPatientDoctor() {
        allow(StaffPermission.CREATE_APPOINTMENTS);
        when(patientValidator.existsByIdAndClinicId(patientId, clinicId)).thenReturn(true);
        givenDoctor();
    }

    @Test
    void createRejectsInvalidTimeRanges() {
        givenPatientDoctor();
        LocalDateTime start = nextMonday(10, 0);

        assertThrows(IllegalArgumentException.class, () -> service.createAppointment(userId, clinicId,
                command(patientId, null, null, null, null, null, start, false)));
        assertThrows(IllegalArgumentException.class, () -> service.createAppointment(userId, clinicId,
                command(patientId, null, null, null, null, start, start, false)));
        assertThrows(IllegalArgumentException.class, () -> service.createAppointment(userId, clinicId,
                command(patientId, null, null, null, null, start, start.minusHours(1), false)));
    }

    @Test
    void createRejectsAppointmentsCrossingMidnight() {
        givenPatientDoctor();
        LocalDateTime start = nextMonday(23, 0);

        assertThrows(IllegalArgumentException.class, () -> service.createAppointment(userId, clinicId,
                command(patientId, null, null, null, null, start, start.plusHours(2), false)));
    }

    @Test
    void createRejectsStartInThePast() {
        givenPatientDoctor();
        LocalDateTime past = LocalDateTime.now().minusDays(1);

        assertThrows(IllegalArgumentException.class, () -> service.createAppointment(userId, clinicId,
                command(patientId, null, null, null, null, past, past.plusHours(1), false)));
    }

    @Test
    void createRejectsAppointmentsOutsideClinicSchedule() {
        givenPatientDoctor();
        when(clinicScheduleService.getEffectiveDay(eq(clinicId), any(DayOfWeek.class)))
                .thenReturn(ClinicSchedule.builder().open(false).startTime(LocalTime.of(8, 0)).endTime(LocalTime.of(20, 0)).build());

        assertThrows(IllegalStateException.class,
                () -> service.createAppointment(userId, clinicId, simple(nextMonday(10, 0))));
        verify(appointmentRepository, never()).save(any());
    }

    @Test
    void externalImportSkipsPastAndScheduleAndOverlapChecks() {
        givenPatientDoctor();
        givenSave();
        LocalDateTime past = LocalDateTime.now().minusDays(3).withHour(3).withMinute(0);

        Appointment imported = service.createAppointment(userId, clinicId,
                command(patientId, roomId, null, null, null, past, past.plusHours(1), true));

        assertEquals(roomId, imported.getRoomId());
        verifyNoInteractions(clinicScheduleService, roomValidator, roomBlockRepository);
        verify(appointmentRepository, never()).findActiveByDoctorAndRange(any(), any(), any(), any());
    }

    // ---------- createAppointment: cotizaciones ----------

    @Test
    void createRejectsUnknownOrNotAcceptedQuotation() {
        givenPatientDoctor();
        givenOpenSchedule();
        UUID quotationId = UUID.randomUUID();
        when(quotationValidator.findAcceptedQuotation(quotationId, patientId, clinicId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> service.createAppointment(userId, clinicId,
                command(patientId, null, quotationId, null, null, nextMonday(10, 0), nextMonday(11, 0), false)));
    }

    @Test
    void createRejectsItemsThatDoNotBelongToTheQuotation() {
        givenPatientDoctor();
        givenOpenSchedule();
        UUID quotationId = UUID.randomUUID();
        UUID validItem = UUID.randomUUID();
        when(quotationValidator.findAcceptedQuotation(quotationId, patientId, clinicId)).thenReturn(Optional.of(
                new AcceptedQuotationSnapshot(quotationId,
                        List.of(new QuotationItemSnapshot(validItem, "Limpieza", List.of())))));

        assertThrows(IllegalArgumentException.class, () -> service.createAppointment(userId, clinicId,
                command(patientId, null, quotationId, null, List.of(validItem, UUID.randomUUID()),
                        nextMonday(10, 0), nextMonday(11, 0), false)));
    }

    @Test
    void createRejectsItemsWithoutQuotation() {
        givenPatientDoctor();
        givenOpenSchedule();

        assertThrows(IllegalArgumentException.class, () -> service.createAppointment(userId, clinicId,
                command(patientId, null, null, UUID.randomUUID(), null, nextMonday(10, 0), nextMonday(11, 0), false)));
    }

    @Test
    void createLinksQuotationAndDeduplicatesItems() {
        givenPatientDoctor();
        givenOpenSchedule();
        givenSave();
        UUID quotationId = UUID.randomUUID();
        UUID itemA = UUID.randomUUID();
        UUID itemB = UUID.randomUUID();
        when(quotationValidator.findAcceptedQuotation(quotationId, patientId, clinicId)).thenReturn(Optional.of(
                new AcceptedQuotationSnapshot(quotationId, List.of(
                        new QuotationItemSnapshot(itemA, "A", List.of()),
                        new QuotationItemSnapshot(itemB, "B", List.of())))));

        Appointment created = service.createAppointment(userId, clinicId, command(patientId, null, quotationId, null,
                Arrays.asList(itemA, null, itemB, itemA), nextMonday(10, 0), nextMonday(11, 0), false));

        assertEquals(List.of(itemA, itemB), created.getQuotationItemIds());
        assertEquals(itemA, created.getQuotationItemId());
        assertEquals(quotationId, created.getQuotationId());
    }

    @Test
    void createUsesLegacySingleItemWhenListIsEmpty() {
        givenPatientDoctor();
        givenOpenSchedule();
        givenSave();
        UUID quotationId = UUID.randomUUID();
        UUID item = UUID.randomUUID();
        when(quotationValidator.findAcceptedQuotation(quotationId, patientId, clinicId)).thenReturn(Optional.of(
                new AcceptedQuotationSnapshot(quotationId, List.of(new QuotationItemSnapshot(item, "A", List.of())))));

        Appointment created = service.createAppointment(userId, clinicId, command(patientId, null, quotationId, item,
                List.of(), nextMonday(10, 0), nextMonday(11, 0), false));

        assertEquals(List.of(item), created.getQuotationItemIds());
    }

    @Test
    void createWithQuotationButNoItemsOnlyChecksTheQuotation() {
        givenPatientDoctor();
        givenOpenSchedule();
        givenSave();
        UUID quotationId = UUID.randomUUID();
        when(quotationValidator.findAcceptedQuotation(quotationId, patientId, clinicId)).thenReturn(Optional.of(
                new AcceptedQuotationSnapshot(quotationId, List.of())));

        Appointment created = service.createAppointment(userId, clinicId, command(patientId, null, quotationId, null,
                null, nextMonday(10, 0), nextMonday(11, 0), false));

        assertNull(created.getQuotationItemId());
        assertTrue(created.getQuotationItemIds().isEmpty());
    }

    // ---------- createAppointment: traslapes ----------

    @Test
    void createRejectsDoctorOverlap() {
        givenPatientDoctor();
        givenOpenSchedule();
        LocalDateTime start = nextMonday(10, 0);
        Appointment other = Appointment.builder().id(UUID.randomUUID()).scheduledStart(start.minusMinutes(30))
                .scheduledEnd(start.plusMinutes(30)).status(AppointmentStatus.SCHEDULED).build();
        when(appointmentRepository.findActiveByDoctorAndRange(eq(doctorId), eq(clinicId), any(), any()))
                .thenReturn(List.of(other));

        assertThrows(IllegalStateException.class, () -> service.createAppointment(userId, clinicId, simple(start)));
        verify(appointmentRepository, never()).save(any());
    }

    @Test
    void createAllowsBackToBackAppointmentsOfTheSameDoctor() {
        givenPatientDoctor();
        givenOpenSchedule();
        givenSave();
        LocalDateTime start = nextMonday(10, 0);
        Appointment previous = Appointment.builder().id(UUID.randomUUID()).scheduledStart(start.minusHours(1))
                .scheduledEnd(start).status(AppointmentStatus.SCHEDULED).build();
        when(appointmentRepository.findActiveByDoctorAndRange(eq(doctorId), eq(clinicId), any(), any()))
                .thenReturn(List.of(previous));

        assertNotNull(service.createAppointment(userId, clinicId, simple(start)));
    }

    @Test
    void createRejectsInactiveRoom() {
        givenPatientDoctor();
        givenOpenSchedule();
        when(roomValidator.findActiveRoom(roomId, clinicId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> service.createAppointment(userId, clinicId,
                command(patientId, roomId, null, null, null, nextMonday(10, 0), nextMonday(11, 0), false)));
    }

    @Test
    void createRejectsRoomOverlapAndRoomBlocks() {
        givenPatientDoctor();
        givenOpenSchedule();
        when(roomValidator.findActiveRoom(roomId, clinicId)).thenReturn(Optional.of(new RoomSnapshot(roomId, clinicId, "S1")));
        when(appointmentRepository.existsOverlappingAppointmentByRoom(eq(roomId), eq(clinicId), any(), any(), any()))
                .thenReturn(true)
                .thenReturn(false);
        when(roomBlockRepository.existsOverlappingActiveByRoom(eq(roomId), eq(clinicId), any(), any())).thenReturn(true);
        CreateAppointmentCommand withRoom = command(patientId, roomId, null, null, null,
                nextMonday(10, 0), nextMonday(11, 0), false);

        IllegalStateException occupied = assertThrows(IllegalStateException.class,
                () -> service.createAppointment(userId, clinicId, withRoom));
        assertTrue(occupied.getMessage().contains("ocupado"));

        IllegalStateException blocked = assertThrows(IllegalStateException.class,
                () -> service.createAppointment(userId, clinicId, withRoom));
        assertTrue(blocked.getMessage().contains("bloqueado"));
    }

    @Test
    void legacyConstructorWithoutRoomDependenciesStillChecksRoomOverlapOnly() {
        AppointmentService legacy = new AppointmentService(appointmentRepository, clinicScheduleService,
                patientValidator, staffValidator, quotationValidator, reservationService, eventPublisher,
                permissionChecker);
        givenPatientDoctor();
        givenOpenSchedule();
        givenSave();
        when(appointmentRepository.existsOverlappingAppointmentByRoom(eq(roomId), eq(clinicId), any(), any(), any()))
                .thenReturn(false);

        Appointment created = legacy.createAppointment(userId, clinicId,
                command(patientId, roomId, null, null, null, nextMonday(10, 0), nextMonday(11, 0), false));

        assertEquals(roomId, created.getRoomId());
    }

    // ---------- createAppointment: exito ----------

    @Test
    void createPersistsScheduledAppointmentPublishesEventAndTriggersReservation() {
        givenPatientDoctor();
        givenOpenSchedule();
        givenSave();
        when(roomValidator.findActiveRoom(roomId, clinicId)).thenReturn(Optional.of(new RoomSnapshot(roomId, clinicId, "S1")));
        LocalDateTime start = nextMonday(10, 0);

        Appointment created = service.createAppointment(userId, clinicId,
                command(patientId, roomId, null, null, null, start, start.plusHours(1), false));

        assertEquals(AppointmentStatus.SCHEDULED, created.getStatus());
        assertEquals(clinicId, created.getClinicId());
        assertEquals(doctorId, created.getDoctorStaffId());
        assertEquals("Consulta", created.getReason());
        assertEquals("notas", created.getNotes());
        verify(eventPublisher).publish(eq(DomainEventRoutingKeys.APPOINTMENT_SCHEDULED), any());
        verify(reservationService).processReservation(created);
    }

    // ---------- series ----------

    private CreateAppointmentSeriesCommand series(RecurrenceFrequency frequency, int count) {
        LocalDateTime start = nextMonday(10, 0);
        return new CreateAppointmentSeriesCommand(patientId, doctorId, null, null, null, null,
                start, start.plusHours(1), frequency, count, "Terapia", null);
    }

    @Test
    void seriesRejectsUserWithoutPermissionAndInvalidRepeatCounts() {
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.CREATE_APPOINTMENTS))
                .thenReturn(false)
                .thenReturn(true);

        assertThrows(ClinicAccessDeniedException.class,
                () -> service.createAppointmentSeries(userId, clinicId, series(RecurrenceFrequency.DAILY, 2)));
        assertThrows(IllegalArgumentException.class,
                () -> service.createAppointmentSeries(userId, clinicId, series(RecurrenceFrequency.DAILY, 0)));
    }

    @Test
    void seriesRejectsMoreThanFiftyTwoRepetitions() {
        allow(StaffPermission.CREATE_APPOINTMENTS);

        assertThrows(IllegalArgumentException.class,
                () -> service.createAppointmentSeries(userId, clinicId, series(RecurrenceFrequency.WEEKLY, 53)));
        verifyNoInteractions(appointmentRepository);
    }

    @Test
    void seriesCreatesLinkedAppointmentsSpacedByTheFrequency() {
        allow(StaffPermission.CREATE_APPOINTMENTS);
        givenValidCreationContext();
        when(patientValidator.existsByIdAndClinicId(patientId, clinicId)).thenReturn(true);

        for (RecurrenceFrequency frequency : RecurrenceFrequency.values()) {
            List<Appointment> created = service.createAppointmentSeries(userId, clinicId, series(frequency, 3));

            assertEquals(3, created.size());
            UUID seriesId = created.get(0).getSeriesId();
            assertNotNull(seriesId);
            created.forEach(a -> assertEquals(seriesId, a.getSeriesId()));
            LocalDateTime first = created.get(0).getScheduledStart();
            LocalDateTime second = created.get(1).getScheduledStart();
            LocalDateTime third = created.get(2).getScheduledStart();
            switch (frequency) {
                case DAILY -> {
                    assertEquals(first.plusDays(1), second);
                    assertEquals(first.plusDays(2), third);
                }
                case WEEKLY -> {
                    assertEquals(first.plusWeeks(1), second);
                    assertEquals(first.plusWeeks(2), third);
                }
                case BIWEEKLY -> {
                    assertEquals(first.plusWeeks(2), second);
                    assertEquals(first.plusWeeks(4), third);
                }
                case MONTHLY -> {
                    assertEquals(first.plusMonths(1), second);
                    assertEquals(first.plusMonths(2), third);
                }
            }
        }
    }

    // ---------- reprogramar ----------

    @Test
    void rescheduleRejectsUserWithoutEditPermission() {
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.EDIT_APPOINTMENTS)).thenReturn(false);

        assertThrows(ClinicAccessDeniedException.class, () -> service.rescheduleAppointment(
                userId, appointmentId, clinicId, nextMonday(10, 1), nextMonday(11, 1), false));
    }

    @Test
    void rescheduleFailsForUnknownAppointmentAndInvalidRange() {
        allow(StaffPermission.EDIT_APPOINTMENTS);
        when(appointmentRepository.findByIdAndClinicIdForUpdate(appointmentId, clinicId))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(appointment(AppointmentStatus.SCHEDULED)));

        assertThrows(IllegalArgumentException.class, () -> service.rescheduleAppointment(
                userId, appointmentId, clinicId, nextMonday(10, 1), nextMonday(11, 1), false));
        assertThrows(IllegalArgumentException.class, () -> service.rescheduleAppointment(
                userId, appointmentId, clinicId, nextMonday(11, 1), nextMonday(10, 1), false));
    }

    @Test
    void rescheduleRejectsPastStartAndSlotsOutsideTheSchedule() {
        allow(StaffPermission.EDIT_APPOINTMENTS);
        givenLockedAppointment(appointment(AppointmentStatus.SCHEDULED));
        LocalDateTime past = LocalDateTime.now().minusDays(1);
        when(clinicScheduleService.getEffectiveDay(eq(clinicId), any(DayOfWeek.class)))
                .thenReturn(ClinicSchedule.builder().open(false).build());

        assertThrows(IllegalArgumentException.class, () -> service.rescheduleAppointment(
                userId, appointmentId, clinicId, past, past.plusHours(1), false));
        assertThrows(IllegalStateException.class, () -> service.rescheduleAppointment(
                userId, appointmentId, clinicId, nextMonday(10, 1), nextMonday(11, 1), false));
    }

    @Test
    void rescheduleIgnoresTheAppointmentItselfWhenCheckingDoctorOverlap() {
        allow(StaffPermission.EDIT_APPOINTMENTS);
        Appointment current = appointment(AppointmentStatus.SCHEDULED);
        givenLockedAppointment(current);
        givenOpenSchedule();
        givenSave();
        LocalDateTime newStart = nextMonday(10, 0).plusMinutes(30);
        when(appointmentRepository.findActiveByDoctorAndRange(eq(doctorId), eq(clinicId), any(), any()))
                .thenReturn(List.of(current));

        Appointment moved = service.rescheduleAppointment(userId, appointmentId, clinicId, newStart,
                newStart.plusHours(1), false);

        assertEquals(newStart, moved.getScheduledStart());
        verify(eventPublisher).publish(eq(DomainEventRoutingKeys.APPOINTMENT_RESCHEDULED), any());
        verify(reservationService).processReservation(moved);
    }

    @Test
    void rescheduleRejectsOverlapWithAnotherAppointmentOfTheDoctor() {
        allow(StaffPermission.EDIT_APPOINTMENTS);
        givenLockedAppointment(appointment(AppointmentStatus.SCHEDULED));
        givenOpenSchedule();
        LocalDateTime newStart = nextMonday(14, 1);
        Appointment other = Appointment.builder().id(UUID.randomUUID()).scheduledStart(newStart)
                .scheduledEnd(newStart.plusHours(1)).status(AppointmentStatus.CONFIRMED).build();
        when(appointmentRepository.findActiveByDoctorAndRange(eq(doctorId), eq(clinicId), any(), any()))
                .thenReturn(List.of(other));

        assertThrows(IllegalStateException.class, () -> service.rescheduleAppointment(
                userId, appointmentId, clinicId, newStart, newStart.plusHours(1), false));
    }

    @Test
    void rescheduleChecksRoomWhenTheAppointmentHasOne() {
        allow(StaffPermission.EDIT_APPOINTMENTS);
        Appointment withRoom = appointment(AppointmentStatus.CONFIRMED);
        withRoom.setRoomId(roomId);
        givenLockedAppointment(withRoom);
        givenOpenSchedule();
        when(roomValidator.findActiveRoom(roomId, clinicId))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(new RoomSnapshot(roomId, clinicId, "S1")));
        when(appointmentRepository.existsOverlappingAppointmentByRoom(eq(roomId), eq(clinicId), any(), any(), eq(appointmentId)))
                .thenReturn(false);
        when(roomBlockRepository.existsOverlappingActiveByRoom(eq(roomId), eq(clinicId), any(), any())).thenReturn(true);

        assertThrows(IllegalArgumentException.class, () -> service.rescheduleAppointment(
                userId, appointmentId, clinicId, nextMonday(10, 1), nextMonday(11, 1), false));
        assertThrows(IllegalStateException.class, () -> service.rescheduleAppointment(
                userId, appointmentId, clinicId, nextMonday(10, 1), nextMonday(11, 1), false));
    }

    @Test
    void rescheduleRejectsTerminalAppointmentsAndExternalImportSkipsChecks() {
        allow(StaffPermission.EDIT_APPOINTMENTS);
        Appointment completed = appointment(AppointmentStatus.COMPLETED);
        givenLockedAppointment(completed);

        assertThrows(IllegalStateException.class, () -> service.rescheduleAppointment(
                userId, appointmentId, clinicId, nextMonday(10, 1), nextMonday(11, 1), true));

        verifyNoInteractions(clinicScheduleService);
        verify(appointmentRepository, never()).save(any());
    }

    @Test
    void internalRescheduleOverloadsSkipPermissionCheck() {
        Appointment current = appointment(AppointmentStatus.SCHEDULED);
        givenLockedAppointment(current);
        givenSave();
        LocalDateTime past = LocalDateTime.now().minusDays(2).withHour(9).withMinute(0);

        Appointment moved = service.rescheduleAppointment(appointmentId, clinicId, past, past.plusHours(1), true);

        assertEquals(past, moved.getScheduledStart());
        verifyNoInteractions(permissionChecker);
    }

    // ---------- cambios de estado ----------

    @Test
    void transitionRequiresCancelPermissionForCancellationAndEditPermissionOtherwise() {
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.CANCEL_APPOINTMENTS)).thenReturn(false);
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.EDIT_APPOINTMENTS)).thenReturn(false);

        assertThrows(ClinicAccessDeniedException.class, () -> service.transitionStatus(
                userId, appointmentId, clinicId, AppointmentStatus.CANCELLED, "x", userId));
        assertThrows(ClinicAccessDeniedException.class, () -> service.transitionStatus(
                userId, appointmentId, clinicId, AppointmentStatus.CONFIRMED, null, null));

        verify(permissionChecker).hasPermission(clinicId, userId, StaffPermission.CANCEL_APPOINTMENTS);
        verify(permissionChecker).hasPermission(clinicId, userId, StaffPermission.EDIT_APPOINTMENTS);
    }

    @Test
    void confirmingDoesNotReleaseReservedMaterials() {
        allow(StaffPermission.EDIT_APPOINTMENTS);
        Appointment current = appointment(AppointmentStatus.SCHEDULED);
        current.setMaterialsReserved(true);
        givenLockedAppointment(current);
        givenSave();

        Appointment result = service.transitionStatus(userId, appointmentId, clinicId,
                AppointmentStatus.CONFIRMED, null, null);

        assertEquals(AppointmentStatus.CONFIRMED, result.getStatus());
        assertTrue(result.isMaterialsReserved());
        // Confirmar solo avisa appointment.confirmed (para el chatbot); no libera los materiales.
        verify(eventPublisher).publish(eq(DomainEventRoutingKeys.APPOINTMENT_CONFIRMED), any());
        verify(eventPublisher, never()).publish(eq(DomainEventRoutingKeys.MATERIAL_RESERVATION_RELEASED), any());
    }

    @Test
    void completingReleasesReservedMaterialsAndPublishesReleaseEvent() {
        allow(StaffPermission.EDIT_APPOINTMENTS);
        Appointment current = appointment(AppointmentStatus.CONFIRMED);
        current.setMaterialsReserved(true);
        givenLockedAppointment(current);
        givenSave();

        Appointment result = service.transitionStatus(userId, appointmentId, clinicId,
                AppointmentStatus.COMPLETED, null, null);

        assertEquals(AppointmentStatus.COMPLETED, result.getStatus());
        assertFalse(result.isMaterialsReserved());
        verify(eventPublisher).publish(eq(DomainEventRoutingKeys.MATERIAL_RESERVATION_RELEASED), any());
        verify(eventPublisher, never()).publish(eq(DomainEventRoutingKeys.APPOINTMENT_CANCELLED), any());
    }

    @Test
    void noShowWithoutReservedMaterialsPublishesNothing() {
        allow(StaffPermission.EDIT_APPOINTMENTS);
        givenLockedAppointment(appointment(AppointmentStatus.SCHEDULED));
        givenSave();

        Appointment result = service.transitionStatus(userId, appointmentId, clinicId,
                AppointmentStatus.NO_SHOW, null, null);

        assertEquals(AppointmentStatus.NO_SHOW, result.getStatus());
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void cancellingStoresReasonReleasesMaterialsAndPublishesBothEvents() {
        allow(StaffPermission.CANCEL_APPOINTMENTS);
        Appointment current = appointment(AppointmentStatus.CONFIRMED);
        current.setMaterialsReserved(true);
        givenLockedAppointment(current);
        givenSave();

        Appointment result = service.transitionStatus(userId, appointmentId, clinicId,
                AppointmentStatus.CANCELLED, "Paciente enfermo", userId);

        assertEquals(AppointmentStatus.CANCELLED, result.getStatus());
        assertEquals("Paciente enfermo", result.getCancellationReason());
        assertEquals(userId, result.getCancelledByUserId());
        assertNotNull(result.getCancelledAt());
        verify(eventPublisher).publish(eq(DomainEventRoutingKeys.MATERIAL_RESERVATION_RELEASED), any());
        verify(eventPublisher).publish(eq(DomainEventRoutingKeys.APPOINTMENT_CANCELLED), any());
    }

    @Test
    void terminalAppointmentsCannotChangeState() {
        allow(StaffPermission.EDIT_APPOINTMENTS);
        givenLockedAppointment(appointment(AppointmentStatus.CANCELLED));

        assertThrows(IllegalStateException.class, () -> service.transitionStatus(
                userId, appointmentId, clinicId, AppointmentStatus.CONFIRMED, null, null));
        verify(appointmentRepository, never()).save(any());
    }

    @Test
    void internalTransitionOverloadSkipsPermissionCheck() {
        givenLockedAppointment(appointment(AppointmentStatus.SCHEDULED));
        givenSave();

        assertEquals(AppointmentStatus.CONFIRMED,
                service.transitionStatus(appointmentId, clinicId, AppointmentStatus.CONFIRMED).getStatus());
        verifyNoInteractions(permissionChecker);
    }

    // ---------- calendario externo, borrado y consultas ----------

    @Test
    void attachExternalCalendarEventStoresTheEventId() {
        Appointment current = appointment(AppointmentStatus.SCHEDULED);
        givenAppointment(current);
        givenSave();

        Appointment result = service.attachExternalCalendarEvent(appointmentId, clinicId, "google-123");

        assertEquals("google-123", result.getExternalCalendarEventId());
    }

    @Test
    void deleteRequiresCancelPermissionRemovesAppointmentAndPublishesEvent() {
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.CANCEL_APPOINTMENTS))
                .thenReturn(false)
                .thenReturn(true);
        Appointment current = appointment(AppointmentStatus.SCHEDULED);
        current.setExternalCalendarEventId("g-1");
        givenLockedAppointment(current);

        assertThrows(ClinicAccessDeniedException.class, () -> service.deleteAppointment(userId, appointmentId, clinicId));
        verify(appointmentRepository, never()).delete(any());

        service.deleteAppointment(userId, appointmentId, clinicId);

        verify(appointmentRepository).delete(current);
        verify(eventPublisher).publish(eq(DomainEventRoutingKeys.APPOINTMENT_DELETED), any());
    }

    @Test
    void getAppointmentFailsWhenItDoesNotExistInTheClinic() {
        when(appointmentRepository.findByIdAndClinicId(appointmentId, clinicId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> service.getAppointment(appointmentId, clinicId));
    }

    @Test
    void queriesRequireViewAgendaPermission() {
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.VIEW_AGENDA)).thenReturn(false);
        LocalDateTime now = LocalDateTime.now();

        assertThrows(ClinicAccessDeniedException.class,
                () -> service.listByClinicRange(userId, clinicId, now, now.plusDays(1)));
        assertThrows(ClinicAccessDeniedException.class, () -> service.listByQuotation(userId, UUID.randomUUID(), clinicId));
        assertThrows(ClinicAccessDeniedException.class, () -> service.listByPatient(userId, patientId, clinicId));
        assertThrows(ClinicAccessDeniedException.class, () -> service.listWithoutPatient(userId, clinicId));
        assertThrows(ClinicAccessDeniedException.class, () -> service.listDoctors(userId, clinicId));

        verifyNoInteractions(appointmentRepository);
    }

    @Test
    void listByClinicRangeRejectsInvalidRanges() {
        allow(StaffPermission.VIEW_AGENDA);
        LocalDateTime now = LocalDateTime.now();

        assertThrows(IllegalArgumentException.class, () -> service.listByClinicRange(userId, clinicId, null, now));
        assertThrows(IllegalArgumentException.class, () -> service.listByClinicRange(userId, clinicId, now, null));
        assertThrows(IllegalArgumentException.class, () -> service.listByClinicRange(userId, clinicId, now, now));
        assertThrows(IllegalArgumentException.class, () -> service.listByClinicRange(userId, clinicId, now.plusDays(1), now));
    }

    @Test
    void listMethodsDelegateToTheRepositoryAndValidators() {
        allow(StaffPermission.VIEW_AGENDA);
        LocalDateTime from = LocalDateTime.now();
        LocalDateTime to = from.plusDays(7);
        UUID quotationId = UUID.randomUUID();
        List<Appointment> range = List.of(appointment(AppointmentStatus.SCHEDULED));
        List<Appointment> byQuotation = List.of(appointment(AppointmentStatus.CONFIRMED));
        List<Appointment> byPatient = List.of(appointment(AppointmentStatus.COMPLETED));
        List<Appointment> noPatient = List.of(appointment(AppointmentStatus.SCHEDULED));
        List<Appointment> completed = List.of(appointment(AppointmentStatus.COMPLETED));
        List<DoctorSnapshot> doctors = List.of(new DoctorSnapshot(doctorId, "Dr. Perez"));
        when(appointmentRepository.findByClinicIdAndRange(clinicId, from, to)).thenReturn(range);
        when(appointmentRepository.findByQuotationIdAndClinicId(quotationId, clinicId)).thenReturn(byQuotation);
        when(appointmentRepository.findByPatientIdAndClinicId(patientId, clinicId)).thenReturn(byPatient);
        when(appointmentRepository.findByClinicIdAndPatientIdIsNull(clinicId)).thenReturn(noPatient);
        when(appointmentRepository.findCompletedByClinicId(clinicId)).thenReturn(completed);
        when(staffValidator.listActiveDoctors(clinicId)).thenReturn(doctors);

        assertSame(range, service.listByClinicRange(userId, clinicId, from, to));
        assertSame(byQuotation, service.listByQuotation(userId, quotationId, clinicId));
        assertSame(byPatient, service.listByPatient(userId, patientId, clinicId));
        assertSame(noPatient, service.listWithoutPatient(userId, clinicId));
        assertSame(completed, service.listCompletedByClinic(clinicId));
        assertSame(doctors, service.listDoctors(userId, clinicId));
    }

    // ---------- asignar paciente ----------

    @Test
    void assignPatientRequiresEditPermission() {
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.EDIT_APPOINTMENTS)).thenReturn(false);

        assertThrows(ClinicAccessDeniedException.class,
                () -> service.assignPatient(userId, appointmentId, clinicId, patientId));
    }

    @Test
    void assignPatientRejectsPatientOutsideClinic() {
        allow(StaffPermission.EDIT_APPOINTMENTS);
        givenAppointment(appointment(AppointmentStatus.SCHEDULED));
        when(patientValidator.existsByIdAndClinicId(patientId, clinicId)).thenReturn(false);

        assertThrows(IllegalArgumentException.class,
                () -> service.assignPatient(userId, appointmentId, clinicId, patientId));
        verify(appointmentRepository, never()).save(any());
    }

    @Test
    void assignPatientLinksTheExistingPatient() {
        allow(StaffPermission.EDIT_APPOINTMENTS);
        Appointment current = appointment(AppointmentStatus.SCHEDULED);
        current.setPatientId(null);
        givenAppointment(current);
        givenSave();
        when(patientValidator.existsByIdAndClinicId(patientId, clinicId)).thenReturn(true);

        Appointment result = service.assignPatient(userId, appointmentId, clinicId, patientId);

        assertEquals(patientId, result.getPatientId());
        assertNotNull(result.getUpdatedAt());
    }

    @Test
    void assignNullPatientAcknowledgesTheAppointmentOnlyOnce() {
        allow(StaffPermission.EDIT_APPOINTMENTS);
        Appointment current = appointment(AppointmentStatus.SCHEDULED);
        current.setPatientId(null);
        current.setNotes("Bloqueo personal");
        givenAppointment(current);
        givenSave();

        service.assignPatient(userId, appointmentId, clinicId, null);
        service.assignPatient(userId, appointmentId, clinicId, null);

        assertEquals("[ACKNOWLEDGED] Bloqueo personal", current.getNotes());
        assertEquals(AppointmentStatus.CONFIRMED, current.getStatus());
        verify(patientValidator, never()).existsByIdAndClinicId(any(), any());
        verify(appointmentRepository, times(2)).save(current);
    }

    @Test
    void assignNullPatientHandlesAppointmentsWithoutNotes() {
        allow(StaffPermission.EDIT_APPOINTMENTS);
        Appointment current = appointment(AppointmentStatus.SCHEDULED);
        current.setNotes(null);
        givenAppointment(current);
        givenSave();

        service.assignPatient(userId, appointmentId, clinicId, null);

        assertEquals("[ACKNOWLEDGED] ", current.getNotes());
        verify(eventPublisher, never()).publish(anyString(), any());
    }
}
