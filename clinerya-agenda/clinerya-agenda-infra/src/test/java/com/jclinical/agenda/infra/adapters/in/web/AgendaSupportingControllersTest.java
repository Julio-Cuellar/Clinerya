package com.jclinical.agenda.infra.adapters.in.web;

import com.jclinical.agenda.domain.model.ClinicSchedule;
import com.jclinical.agenda.domain.model.RoomBlock;
import com.jclinical.agenda.domain.model.RoomBlockType;
import com.jclinical.agenda.domain.model.WaitingListEntry;
import com.jclinical.agenda.domain.ports.in.ManageClinicScheduleUseCase;
import com.jclinical.agenda.domain.ports.in.ManageMaterialReservationSchedulingUseCase;
import com.jclinical.agenda.domain.ports.in.ManageRoomBlocksUseCase;
import com.jclinical.agenda.domain.ports.in.ManageWaitingListUseCase;
import com.jclinical.agenda.infra.adapters.in.web.dto.AddToWaitingListRequest;
import com.jclinical.agenda.infra.adapters.in.web.dto.CreateRoomBlockRequest;
import com.jclinical.agenda.infra.adapters.in.web.dto.DayScheduleRequest;
import com.jclinical.agenda.infra.adapters.in.web.dto.RoomBlockResponse;
import com.jclinical.agenda.infra.adapters.in.web.dto.WaitingListResponse;
import com.jclinical.agenda.infra.adapters.out.persistence.RoomBlockMapper;
import com.jclinical.agenda.infra.adapters.out.persistence.WaitingListMapper;
import com.jclinical.core.security.PlatformAccessDeniedException;
import com.jclinical.users.domain.model.User;
import com.jclinical.users.infra.security.CurrentUserResolver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AgendaSupportingControllersTest {

    @Mock CurrentUserResolver currentUser;
    @Mock ManageClinicScheduleUseCase scheduleUseCase;
    @Mock ManageRoomBlocksUseCase roomBlocksUseCase;
    @Mock RoomBlockMapper roomBlockMapper;
    @Mock ManageWaitingListUseCase waitingListUseCase;
    @Mock WaitingListMapper waitingListMapper;
    @Mock ManageMaterialReservationSchedulingUseCase schedulingUseCase;
    @InjectMocks ClinicScheduleController scheduleController;
    @InjectMocks RoomBlockController roomBlockController;
    @InjectMocks WaitingListController waitingListController;
    @InjectMocks MaterialReservationSchedulerController schedulerController;

    private final UUID clinicId = UUID.randomUUID();
    private final UUID actorId = UUID.randomUUID();

    @Test
    void readsAndReplacesClinicSchedule() {
        var monday = ClinicSchedule.builder().clinicId(clinicId).dayOfWeek(DayOfWeek.MONDAY)
                .open(true).startTime(LocalTime.of(8, 0)).endTime(LocalTime.of(17, 0)).build();
        when(currentUser.getCurrentUserId()).thenReturn(actorId);
        when(scheduleUseCase.getSchedule(actorId, clinicId)).thenReturn(List.of(monday));
        when(scheduleUseCase.updateSchedule(eq(actorId), eq(clinicId), anyList())).thenReturn(List.of(monday));

        var read = scheduleController.getSchedule(clinicId);
        var updated = scheduleController.updateSchedule(clinicId, List.of(
                new DayScheduleRequest(DayOfWeek.MONDAY, true, LocalTime.of(8, 0), LocalTime.of(17, 0))));

        assertEquals(DayOfWeek.MONDAY, read.getBody().getFirst().dayOfWeek());
        assertEquals(LocalTime.of(17, 0), updated.getBody().getFirst().endTime());
        verify(scheduleUseCase).updateSchedule(eq(actorId), eq(clinicId), anyList());
    }

    @Test
    void createsListsAndDeactivatesRoomBlocks() {
        when(currentUser.getCurrentUserId()).thenReturn(actorId);
        var block = RoomBlock.builder().id(UUID.randomUUID()).clinicId(clinicId).roomId(UUID.randomUUID())
                .startsAt(LocalDateTime.of(2026, 5, 1, 10, 0)).endsAt(LocalDateTime.of(2026, 5, 1, 11, 0))
                .type(RoomBlockType.MAINTENANCE).reason("repair").active(true).build();
        var response = new RoomBlockResponse(block.getId(), clinicId, block.getRoomId(), block.getStartsAt(),
                block.getEndsAt(), block.getType(), block.getReason(), actorId, true, null, null);
        when(roomBlocksUseCase.createBlock(eq(actorId), eq(clinicId), org.mockito.ArgumentMatchers.any())).thenReturn(block);
        when(roomBlockMapper.toResponse(block)).thenReturn(response);
        when(roomBlocksUseCase.listByClinicRange(eq(actorId), eq(clinicId), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any())).thenReturn(List.of(block));

        var created = roomBlockController.create(clinicId, new CreateRoomBlockRequest(block.getRoomId(), block.getStartsAt(),
                block.getEndsAt(), block.getType(), block.getReason()));
        var listed = roomBlockController.list(clinicId, block.getStartsAt().minusDays(1), block.getEndsAt().plusDays(1));
        var deleted = roomBlockController.deactivate(clinicId, block.getId());

        assertEquals(201, created.getStatusCode().value());
        assertEquals(block.getId(), created.getBody().id());
        assertEquals(List.of(response), listed.getBody());
        assertEquals(204, deleted.getStatusCode().value());
        verify(roomBlocksUseCase).deactivateBlock(actorId, clinicId, block.getId());
    }

    @Test
    void managesWaitingListAndMapsResponses() {
        when(currentUser.getCurrentUserId()).thenReturn(actorId);
        var entry = WaitingListEntry.builder().id(UUID.randomUUID()).clinicId(clinicId)
                .patientId(UUID.randomUUID()).status(WaitingListEntry.Status.WAITING).build();
        var response = new WaitingListResponse(entry.getId(), clinicId, entry.getPatientId(), null, null,
                null, null, null, null, entry.getStatus(), null, null);
        when(waitingListUseCase.addToWaitingList(eq(clinicId), eq(actorId), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn(entry);
        when(waitingListMapper.toResponse(entry)).thenReturn(response);
        when(waitingListUseCase.listWaitingList(clinicId, actorId, false)).thenReturn(List.of(entry));
        when(waitingListUseCase.updateStatus(clinicId, entry.getId(), actorId, WaitingListEntry.Status.NOTIFIED)).thenReturn(entry);

        var request = new AddToWaitingListRequest(entry.getPatientId(), null, null, LocalDate.now(),
                LocalDate.now().plusDays(5), "MORNING", "urgent");
        var created = waitingListController.addToWaitingList(clinicId, request);
        var listed = waitingListController.getWaitingList(clinicId, false);
        var updated = waitingListController.updateStatus(clinicId, entry.getId(), WaitingListEntry.Status.NOTIFIED);
        var removed = waitingListController.removeFromWaitingList(clinicId, entry.getId());

        assertEquals(201, created.getStatusCode().value());
        assertEquals(List.of(response), listed.getBody());
        assertEquals(200, updated.getStatusCode().value());
        assertEquals(204, removed.getStatusCode().value());
        verify(waitingListUseCase).removeFromWaitingList(clinicId, entry.getId(), actorId);
    }

    @Test
    void schedulerRequiresPlatformAdminAndReturnsProcessedCount() {
        User regularUser = org.mockito.Mockito.mock(User.class);
        when(currentUser.getCurrentUser()).thenReturn(regularUser);
        when(regularUser.isPlatformAdmin()).thenReturn(false);
        assertThrows(PlatformAccessDeniedException.class, schedulerController::runNow);

        User admin = org.mockito.Mockito.mock(User.class);
        when(currentUser.getCurrentUser()).thenReturn(admin);
        when(admin.isPlatformAdmin()).thenReturn(true);
        when(schedulingUseCase.processPendingReservations()).thenReturn(4);
        var response = schedulerController.runNow();
        assertEquals(Map.of("processed", 4), response.getBody());
    }
}
