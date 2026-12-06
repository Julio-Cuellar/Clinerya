package com.jclinical.clinics.infra.adapters.in.web;

import com.jclinical.clinics.domain.model.ClinicRoom;
import com.jclinical.clinics.domain.model.ClinicRoomStaffAssignment;
import com.jclinical.clinics.domain.ports.in.ManageClinicRoomsUseCase;
import com.jclinical.clinics.infra.adapters.in.web.dto.CreateClinicRoomRequest;
import com.jclinical.clinics.infra.adapters.in.web.dto.UpdateClinicRoomRequest;
import com.jclinical.clinics.infra.config.ClinicDomainConfig;
import com.jclinical.users.infra.security.CurrentUserResolver;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ClinicRoomControllerTest {

    private final ManageClinicRoomsUseCase rooms = mock(ManageClinicRoomsUseCase.class);
    private final CurrentUserResolver currentUser = mock(CurrentUserResolver.class);
    private final ClinicRoomController controller = new ClinicRoomController(rooms,
            new ClinicDomainConfig().clinicRoomMapper(), currentUser);
    private final UUID actor = UUID.randomUUID();
    private final UUID clinic = UUID.randomUUID();
    private final UUID roomId = UUID.randomUUID();
    private final UUID staffId = UUID.randomUUID();
    private final LocalDateTime now = LocalDateTime.of(2026, 3, 4, 12, 0);

    @Test
    void createsAndUpdatesRoomResponses() {
        when(currentUser.getCurrentUserId()).thenReturn(actor);
        when(rooms.createRoom(actor, clinic, "Sala A", "A", "#123456", "General")).thenReturn(room());
        var created = controller.createRoom(clinic, new CreateClinicRoomRequest("Sala A", "A", "#123456", "General"));
        assertEquals(201, created.getStatusCode().value());
        assertEquals(roomId, created.getBody().id());
        when(rooms.updateRoom(actor, clinic, roomId, "Sala B", "B", "#654321", "Odontología")).thenReturn(room());
        var updated = controller.updateRoom(clinic, roomId,
                new UpdateClinicRoomRequest("Sala B", "B", "#654321", "Odontología"));
        assertEquals("Consultorio", updated.getBody().name());
    }

    @Test
    void choosesAllOrActiveOnlyRooms() {
        when(currentUser.getCurrentUserId()).thenReturn(actor);
        when(rooms.getRoomsByClinic(actor, clinic)).thenReturn(List.of(room()));
        when(rooms.getActiveRoomsByClinic(actor, clinic)).thenReturn(List.of(room()));
        assertEquals(1, controller.getRooms(clinic, false).getBody().size());
        assertEquals(1, controller.getRooms(clinic, true).getBody().size());
        verify(rooms).getRoomsByClinic(actor, clinic);
        verify(rooms).getActiveRoomsByClinic(actor, clinic);
    }

    @Test
    void activatesAndDeactivatesRoom() {
        when(currentUser.getCurrentUserId()).thenReturn(actor);
        assertEquals(204, controller.deactivateRoom(clinic, roomId).getStatusCode().value());
        assertEquals(204, controller.activateRoom(clinic, roomId).getStatusCode().value());
        verify(rooms).deactivateRoom(actor, clinic, roomId);
        verify(rooms).activateRoom(actor, clinic, roomId);
    }

    @Test
    void mapsAssignmentsAndDelegatesAssignAndUnassign() {
        when(currentUser.getCurrentUserId()).thenReturn(actor);
        var assignment = assignment();
        when(rooms.getStaffAssignments(actor, clinic, roomId)).thenReturn(List.of(assignment));
        when(rooms.assignStaff(actor, clinic, roomId, staffId)).thenReturn(assignment);

        var listed = controller.getAssignedStaff(clinic, roomId);
        var assigned = controller.assignStaff(clinic, roomId, staffId);

        assertEquals(staffId, listed.getBody().getFirst().staffId());
        assertEquals(assignment.getId(), assigned.getBody().id());
        assertEquals(204, controller.unassignStaff(clinic, roomId, staffId).getStatusCode().value());
        verify(rooms).unassignStaff(actor, clinic, roomId, staffId);
    }

    private ClinicRoom room() {
        return ClinicRoom.builder().id(roomId).clinicId(clinic).name("Consultorio").code("C1")
                .colorHex("#123456").active(true).createdAt(now).updatedAt(now).build();
    }

    private ClinicRoomStaffAssignment assignment() {
        return ClinicRoomStaffAssignment.builder().id(UUID.randomUUID()).clinicId(clinic).roomId(roomId)
                .staffId(staffId).active(true).assignedAt(now).createdAt(now).updatedAt(now).build();
    }
}
