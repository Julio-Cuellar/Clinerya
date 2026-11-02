package com.jclinical.agenda.domain.service;

import com.jclinical.agenda.domain.model.ClinicSchedule;
import com.jclinical.agenda.domain.ports.in.ManageClinicScheduleUseCase.DayScheduleCommand;
import com.jclinical.agenda.domain.ports.out.ClinicScheduleRepositoryPort;
import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.core.security.StaffPermission;
import com.jclinical.core.security.StaffPermissionCheckerPort;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ClinicScheduleServiceTest {

    @Mock
    private ClinicScheduleRepositoryPort scheduleRepository;
    @Mock
    private StaffPermissionCheckerPort permissionChecker;

    @InjectMocks
    private ClinicScheduleService service;

    private final UUID clinicId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();

    // ---------- getSchedule ----------

    @Test
    void getScheduleReturnsSevenDaysOrderedFromMondayWithDefaultsForMissingOnes() {
        ClinicSchedule saturday = ClinicSchedule.builder().clinicId(clinicId).dayOfWeek(DayOfWeek.SATURDAY)
                .open(true).startTime(LocalTime.of(9, 0)).endTime(LocalTime.of(13, 0)).build();
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.VIEW_AGENDA)).thenReturn(true);
        when(scheduleRepository.findByClinicId(clinicId)).thenReturn(List.of(saturday));

        List<ClinicSchedule> week = service.getSchedule(userId, clinicId);

        assertEquals(7, week.size());
        assertEquals(DayOfWeek.MONDAY, week.get(0).getDayOfWeek());
        assertEquals(DayOfWeek.SUNDAY, week.get(6).getDayOfWeek());
        assertEquals(LocalTime.of(9, 0), week.get(5).getStartTime());
        assertEquals(LocalTime.of(8, 0), week.get(0).getStartTime());
        assertEquals(LocalTime.of(20, 0), week.get(0).getEndTime());
        assertTrue(week.get(0).isOpen());
        assertFalse(week.get(6).isOpen());
    }

    @Test
    void getScheduleRejectsUserWithoutViewAgendaPermission() {
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.VIEW_AGENDA)).thenReturn(false);

        assertThrows(ClinicAccessDeniedException.class, () -> service.getSchedule(userId, clinicId));

        verifyNoInteractions(scheduleRepository);
    }

    @Test
    void internalOverloadWithoutActingUserSkipsPermissionCheck() {
        // Ruta interna documentada en ManageClinicScheduleUseCase: la validacion de horario
        // al crear/reprogramar citas consulta el horario sin usuario. Si alguien la llega a
        // exponer en un controlador, este test debe fallar a proposito y revisarse.
        when(scheduleRepository.findByClinicId(clinicId)).thenReturn(List.of());

        List<ClinicSchedule> week = service.getSchedule(clinicId);

        assertEquals(7, week.size());
        verifyNoInteractions(permissionChecker);
    }

    // ---------- updateSchedule ----------

    @Test
    void updateScheduleRejectsUserWithoutManageSchedulesPermission() {
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.MANAGE_SCHEDULES)).thenReturn(false);

        assertThrows(ClinicAccessDeniedException.class, () -> service.updateSchedule(userId, clinicId,
                List.of(new DayScheduleCommand(DayOfWeek.MONDAY, true, LocalTime.of(8, 0), LocalTime.of(14, 0)))));

        verify(scheduleRepository, never()).save(any());
    }

    @Test
    void updateScheduleRejectsOpenDayWithoutTimes() {
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.MANAGE_SCHEDULES)).thenReturn(true);

        assertThrows(IllegalArgumentException.class, () -> service.updateSchedule(userId, clinicId,
                List.of(new DayScheduleCommand(DayOfWeek.MONDAY, true, null, LocalTime.of(14, 0)))));
        assertThrows(IllegalArgumentException.class, () -> service.updateSchedule(userId, clinicId,
                List.of(new DayScheduleCommand(DayOfWeek.MONDAY, true, LocalTime.of(8, 0), null))));

        verify(scheduleRepository, never()).save(any());
    }

    @Test
    void updateScheduleRejectsStartNotBeforeEnd() {
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.MANAGE_SCHEDULES)).thenReturn(true);

        assertThrows(IllegalArgumentException.class, () -> service.updateSchedule(userId, clinicId,
                List.of(new DayScheduleCommand(DayOfWeek.TUESDAY, true, LocalTime.of(14, 0), LocalTime.of(14, 0)))));
        assertThrows(IllegalArgumentException.class, () -> service.updateSchedule(userId, clinicId,
                List.of(new DayScheduleCommand(DayOfWeek.TUESDAY, true, LocalTime.of(18, 0), LocalTime.of(9, 0)))));
    }

    @Test
    void updateScheduleAllowsClosedDayWithoutTimes() {
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.MANAGE_SCHEDULES)).thenReturn(true);
        when(scheduleRepository.findByClinicIdAndDayOfWeek(clinicId, DayOfWeek.SUNDAY)).thenReturn(Optional.empty());
        when(scheduleRepository.findByClinicId(clinicId)).thenReturn(List.of());

        service.updateSchedule(userId, clinicId, List.of(new DayScheduleCommand(DayOfWeek.SUNDAY, false, null, null)));

        ArgumentCaptor<ClinicSchedule> captor = ArgumentCaptor.forClass(ClinicSchedule.class);
        verify(scheduleRepository).save(captor.capture());
        assertFalse(captor.getValue().isOpen());
        assertEquals(DayOfWeek.SUNDAY, captor.getValue().getDayOfWeek());
    }

    @Test
    void updateScheduleCreatesMissingDayAndUpdatesExistingOne() {
        ClinicSchedule existing = ClinicSchedule.builder().id(UUID.randomUUID()).clinicId(clinicId)
                .dayOfWeek(DayOfWeek.MONDAY).open(false).build();
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.MANAGE_SCHEDULES)).thenReturn(true);
        when(scheduleRepository.findByClinicIdAndDayOfWeek(clinicId, DayOfWeek.MONDAY)).thenReturn(Optional.of(existing));
        when(scheduleRepository.findByClinicIdAndDayOfWeek(clinicId, DayOfWeek.TUESDAY)).thenReturn(Optional.empty());
        when(scheduleRepository.findByClinicId(clinicId)).thenReturn(List.of(existing));

        List<ClinicSchedule> result = service.updateSchedule(userId, clinicId, List.of(
                new DayScheduleCommand(DayOfWeek.MONDAY, true, LocalTime.of(9, 0), LocalTime.of(15, 0)),
                new DayScheduleCommand(DayOfWeek.TUESDAY, true, LocalTime.of(10, 0), LocalTime.of(16, 0))));

        assertTrue(existing.isOpen());
        assertEquals(LocalTime.of(9, 0), existing.getStartTime());
        assertEquals(LocalTime.of(15, 0), existing.getEndTime());
        ArgumentCaptor<ClinicSchedule> captor = ArgumentCaptor.forClass(ClinicSchedule.class);
        verify(scheduleRepository, times(2)).save(captor.capture());
        ClinicSchedule created = captor.getAllValues().get(1);
        assertEquals(DayOfWeek.TUESDAY, created.getDayOfWeek());
        assertEquals(clinicId, created.getClinicId());
        assertEquals(LocalTime.of(10, 0), created.getStartTime());
        assertEquals(7, result.size());
    }

    // ---------- getEffectiveDay ----------

    @Test
    void getEffectiveDayReturnsPersistedScheduleWhenPresent() {
        ClinicSchedule persisted = ClinicSchedule.builder().clinicId(clinicId).dayOfWeek(DayOfWeek.FRIDAY)
                .open(true).startTime(LocalTime.of(7, 0)).endTime(LocalTime.of(12, 0)).build();
        when(scheduleRepository.findByClinicIdAndDayOfWeek(clinicId, DayOfWeek.FRIDAY)).thenReturn(Optional.of(persisted));

        assertEquals(persisted, service.getEffectiveDay(clinicId, DayOfWeek.FRIDAY));
    }

    @Test
    void getEffectiveDayFallsBackToDefaultSchedule() {
        when(scheduleRepository.findByClinicIdAndDayOfWeek(clinicId, DayOfWeek.SUNDAY)).thenReturn(Optional.empty());
        when(scheduleRepository.findByClinicIdAndDayOfWeek(clinicId, DayOfWeek.WEDNESDAY)).thenReturn(Optional.empty());

        assertFalse(service.getEffectiveDay(clinicId, DayOfWeek.SUNDAY).isOpen());
        assertTrue(service.getEffectiveDay(clinicId, DayOfWeek.WEDNESDAY).isOpen());
    }

    // ---------- modelo ----------

    @Test
    void scheduleCoversOnlyIntervalsInsideOpeningHours() {
        ClinicSchedule open = ClinicSchedule.builder().open(true)
                .startTime(LocalTime.of(8, 0)).endTime(LocalTime.of(20, 0)).build();
        ClinicSchedule closed = ClinicSchedule.builder().open(false)
                .startTime(LocalTime.of(8, 0)).endTime(LocalTime.of(20, 0)).build();

        assertTrue(open.covers(LocalTime.of(8, 0), LocalTime.of(20, 0)));
        assertTrue(open.covers(LocalTime.of(10, 0), LocalTime.of(11, 0)));
        assertFalse(open.covers(LocalTime.of(7, 59), LocalTime.of(9, 0)));
        assertFalse(open.covers(LocalTime.of(19, 0), LocalTime.of(20, 1)));
        assertFalse(closed.covers(LocalTime.of(10, 0), LocalTime.of(11, 0)));
    }
}
