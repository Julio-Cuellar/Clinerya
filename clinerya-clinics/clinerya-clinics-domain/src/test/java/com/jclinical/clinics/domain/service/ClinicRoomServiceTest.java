package com.jclinical.clinics.domain.service;

import com.jclinical.clinics.domain.model.ClinicRoom;
import com.jclinical.clinics.domain.model.ClinicRoomStaffAssignment;
import com.jclinical.clinics.domain.ports.out.ClinicRoomRepositoryPort;
import com.jclinical.clinics.domain.ports.out.ClinicRoomStaffAssignmentRepositoryPort;
import com.jclinical.core.plan.ClinicPlanCode;
import com.jclinical.core.plan.PlanLimitExceededException;
import com.jclinical.core.plan.PlanLimitType;
import com.jclinical.core.plan.PlanSnapshot;
import com.jclinical.core.plan.PlanStatus;
import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.core.security.StaffPermission;
import com.jclinical.core.security.StaffPermissionCheckerPort;
import com.jclinical.staff.domain.model.ClinicStaff;
import com.jclinical.staff.domain.model.StaffRole;
import com.jclinical.staff.domain.ports.out.ClinicStaffRepositoryPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ClinicRoomServiceTest {

    @Mock private ClinicRoomRepositoryPort roomRepository;
    @Mock private ClinicRoomStaffAssignmentRepositoryPort assignmentRepository;
    @Mock private ClinicStaffRepositoryPort clinicStaffRepository;
    @Mock private StaffPermissionCheckerPort permissionChecker;

    private ClinicRoomService service;
    private ClinicPlanCode planCode = ClinicPlanCode.MAX;

    private final UUID clinicId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final UUID roomId = UUID.randomUUID();
    private final UUID staffId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = new ClinicRoomService(roomRepository, assignmentRepository, clinicStaffRepository, permissionChecker,
                id -> Optional.of(new PlanSnapshot(planCode, PlanStatus.ACTIVE, 0, 0L)));
    }

    private void allow(StaffPermission permission) {
        when(permissionChecker.hasPermission(clinicId, userId, permission)).thenReturn(true);
    }

    private ClinicRoom room(boolean active) {
        return ClinicRoom.builder().id(roomId).clinicId(clinicId).name("Sillon 1").code("S1")
                .colorHex("#111111").description("Principal").active(active).build();
    }

    private ClinicStaff doctor() {
        return ClinicStaff.builder().id(staffId).clinicId(clinicId).role(StaffRole.DOCTOR).active(true).build();
    }

    // ---------- limites del plan ----------

    @Test
    void createRoomIsBlockedAtThePlanLimitWithoutTouchingExistingRooms() {
        planCode = ClinicPlanCode.PLUS;
        allow(StaffPermission.CREATE_ROOMS);
        when(roomRepository.existsByNameAndClinicId("Sillon 2", clinicId, null)).thenReturn(false);
        when(roomRepository.findActiveByClinicId(clinicId)).thenReturn(List.of(room(true)));

        PlanLimitExceededException ex = assertThrows(PlanLimitExceededException.class,
                () -> service.createRoom(userId, clinicId, "Sillon 2", null, null, null));

        assertEquals(PlanLimitType.ROOMS, ex.limitType());
        assertEquals(1, ex.limit());
        verify(roomRepository, never()).save(any());
    }

    @Test
    void createRoomIsAllowedBelowThePlanLimit() {
        planCode = ClinicPlanCode.PRO;
        allow(StaffPermission.CREATE_ROOMS);
        when(roomRepository.existsByNameAndClinicId("Sillon 2", clinicId, null)).thenReturn(false);
        when(roomRepository.findActiveByClinicId(clinicId)).thenReturn(List.of(room(true), room(true)));
        when(roomRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        assertNotNull(service.createRoom(userId, clinicId, "Sillon 2", null, null, null));
    }

    @Test
    void maxPlanHasNoRoomCap() {
        allow(StaffPermission.CREATE_ROOMS);
        when(roomRepository.existsByNameAndClinicId("Sillon 99", clinicId, null)).thenReturn(false);
        when(roomRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        assertNotNull(service.createRoom(userId, clinicId, "Sillon 99", null, null, null));
        verify(roomRepository, never()).findActiveByClinicId(any());
    }

    @Test
    void activatingAnInactiveRoomRespectsTheLimitButReactivatingAnActiveOneDoesNot() {
        planCode = ClinicPlanCode.PLUS;
        allow(StaffPermission.EDIT_ROOMS);
        when(roomRepository.findByIdAndClinicId(roomId, clinicId)).thenReturn(Optional.of(room(false)));
        when(roomRepository.findActiveByClinicId(clinicId)).thenReturn(List.of(room(true)));

        assertThrows(PlanLimitExceededException.class, () -> service.activateRoom(userId, clinicId, roomId));
        verify(roomRepository, never()).save(any());

        when(roomRepository.findByIdAndClinicId(roomId, clinicId)).thenReturn(Optional.of(room(true)));
        service.activateRoom(userId, clinicId, roomId);
        verify(roomRepository).save(any());
    }

    // ---------- createRoom ----------

    @Test
    void createRoomRejectsUnauthenticatedUser() {
        assertThrows(ClinicAccessDeniedException.class,
                () -> service.createRoom(null, clinicId, "Sillon", null, null, null));

        verifyNoInteractions(permissionChecker, roomRepository);
    }

    @Test
    void createRoomRequiresName() {
        allow(StaffPermission.CREATE_ROOMS);

        assertThrows(IllegalArgumentException.class, () -> service.createRoom(userId, clinicId, null, null, null, null));
        assertThrows(IllegalArgumentException.class, () -> service.createRoom(userId, clinicId, "  ", null, null, null));

        verify(roomRepository, never()).save(any());
    }

    @Test
    void createRoomRejectsDuplicateName() {
        allow(StaffPermission.CREATE_ROOMS);
        when(roomRepository.existsByNameAndClinicId("Sillon 1", clinicId, null)).thenReturn(true);

        assertThrows(IllegalArgumentException.class,
                () -> service.createRoom(userId, clinicId, " Sillon 1 ", null, null, null));

        verify(roomRepository, never()).save(any());
    }

    @Test
    void createRoomAppliesDefaultColorAndTrimsFields() {
        allow(StaffPermission.CREATE_ROOMS);
        when(roomRepository.existsByNameAndClinicId("Sillon 2", clinicId, null)).thenReturn(false);
        when(roomRepository.save(any(ClinicRoom.class))).thenAnswer(inv -> inv.getArgument(0));

        ClinicRoom created = service.createRoom(userId, clinicId, " Sillon 2 ", " S2 ", null, " Segundo ");

        assertNotNull(created.getId());
        assertEquals(clinicId, created.getClinicId());
        assertEquals("Sillon 2", created.getName());
        assertEquals("S2", created.getCode());
        assertEquals("#3B82F6", created.getColorHex());
        assertEquals("Segundo", created.getDescription());
        assertTrue(created.isActive());
    }

    @Test
    void createRoomKeepsProvidedColorAndLeavesOptionalFieldsNull() {
        allow(StaffPermission.CREATE_ROOMS);
        when(roomRepository.save(any(ClinicRoom.class))).thenAnswer(inv -> inv.getArgument(0));

        ClinicRoom created = service.createRoom(userId, clinicId, "Sala", null, " #FF0000 ", null);

        assertEquals("#FF0000", created.getColorHex());
        assertNull(created.getCode());
        assertNull(created.getDescription());
    }

    // ---------- updateRoom ----------

    @Test
    void updateRoomFailsWhenRoomDoesNotExist() {
        allow(StaffPermission.EDIT_ROOMS);
        when(roomRepository.findByIdAndClinicId(roomId, clinicId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class,
                () -> service.updateRoom(userId, clinicId, roomId, "Nuevo", null, null, null));
    }

    @Test
    void updateRoomRejectsNameUsedByAnotherRoom() {
        allow(StaffPermission.EDIT_ROOMS);
        when(roomRepository.findByIdAndClinicId(roomId, clinicId)).thenReturn(Optional.of(room(true)));
        when(roomRepository.existsByNameAndClinicId("Ocupado", clinicId, roomId)).thenReturn(true);

        assertThrows(IllegalArgumentException.class,
                () -> service.updateRoom(userId, clinicId, roomId, "Ocupado", null, null, null));

        verify(roomRepository, never()).save(any());
    }

    @Test
    void updateRoomReplacesProvidedFieldsAndKeepsTheRest() {
        allow(StaffPermission.EDIT_ROOMS);
        ClinicRoom existing = room(true);
        when(roomRepository.findByIdAndClinicId(roomId, clinicId)).thenReturn(Optional.of(existing));
        when(roomRepository.existsByNameAndClinicId("Sillon A", clinicId, roomId)).thenReturn(false);
        when(roomRepository.save(existing)).thenReturn(existing);

        ClinicRoom updated = service.updateRoom(userId, clinicId, roomId, " Sillon A ", null, " #222222 ", null);

        assertEquals("Sillon A", updated.getName());
        assertEquals("S1", updated.getCode());
        assertEquals("#222222", updated.getColorHex());
        assertEquals("Principal", updated.getDescription());
        assertNotNull(updated.getUpdatedAt());
    }

    @Test
    void updateRoomWithBlankNameKeepsCurrentNameWithoutCheckingDuplicates() {
        allow(StaffPermission.EDIT_ROOMS);
        ClinicRoom existing = room(true);
        when(roomRepository.findByIdAndClinicId(roomId, clinicId)).thenReturn(Optional.of(existing));
        when(roomRepository.save(existing)).thenReturn(existing);

        ClinicRoom updated = service.updateRoom(userId, clinicId, roomId, "   ", " S9 ", null, " Nueva ");

        assertEquals("Sillon 1", updated.getName());
        assertEquals("S9", updated.getCode());
        assertEquals("Nueva", updated.getDescription());
        verify(roomRepository, never()).existsByNameAndClinicId(any(), any(), any());
    }

    // ---------- activar / desactivar ----------

    @Test
    void deactivateAndActivateToggleTheRoom() {
        allow(StaffPermission.EDIT_ROOMS);
        ClinicRoom existing = room(true);
        when(roomRepository.findByIdAndClinicId(roomId, clinicId)).thenReturn(Optional.of(existing));

        service.deactivateRoom(userId, clinicId, roomId);
        assertFalse(existing.isActive());

        service.activateRoom(userId, clinicId, roomId);
        assertTrue(existing.isActive());
        verify(roomRepository, org.mockito.Mockito.times(2)).save(existing);
    }

    @Test
    void deactivateAndActivateFailForUnknownRoom() {
        allow(StaffPermission.EDIT_ROOMS);
        when(roomRepository.findByIdAndClinicId(roomId, clinicId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> service.deactivateRoom(userId, clinicId, roomId));
        assertThrows(IllegalArgumentException.class, () -> service.activateRoom(userId, clinicId, roomId));

        verify(roomRepository, never()).save(any());
    }

    // ---------- consultas ----------

    @Test
    void getRoomsByClinicRequiresViewRoomsPermission() {
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.VIEW_ROOMS)).thenReturn(false);

        assertThrows(ClinicAccessDeniedException.class, () -> service.getRoomsByClinic(userId, clinicId));
    }

    @Test
    void getRoomsByClinicReturnsAllRooms() {
        allow(StaffPermission.VIEW_ROOMS);
        List<ClinicRoom> rooms = List.of(room(true), room(false));
        when(roomRepository.findByClinicId(clinicId)).thenReturn(rooms);

        assertSame(rooms, service.getRoomsByClinic(userId, clinicId));
    }

    @Test
    void getActiveRoomsChecksPermissionOnlyWhenThereIsAnActingUser() {
        List<ClinicRoom> active = List.of(room(true));
        when(roomRepository.findActiveByClinicId(clinicId)).thenReturn(active);

        assertSame(active, service.getActiveRoomsByClinic(clinicId));
        verifyNoInteractions(permissionChecker);

        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.VIEW_ROOMS)).thenReturn(false);
        assertThrows(ClinicAccessDeniedException.class, () -> service.getActiveRoomsByClinic(userId, clinicId));
    }

    @Test
    void getStaffAssignmentsRequiresExistingRoom() {
        allow(StaffPermission.VIEW_ROOMS);
        when(roomRepository.findByIdAndClinicId(roomId, clinicId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> service.getStaffAssignments(userId, clinicId, roomId));
    }

    @Test
    void getStaffAssignmentsReturnsAssignmentsOfTheRoom() {
        allow(StaffPermission.VIEW_ROOMS);
        List<ClinicRoomStaffAssignment> assignments = List.of(ClinicRoomStaffAssignment.builder().build());
        when(roomRepository.findByIdAndClinicId(roomId, clinicId)).thenReturn(Optional.of(room(true)));
        when(assignmentRepository.findByClinicIdAndRoomId(clinicId, roomId)).thenReturn(assignments);

        assertSame(assignments, service.getStaffAssignments(userId, clinicId, roomId));
    }

    // ---------- assignStaff ----------

    @Test
    void assignStaffRequiresAssignRoomStaffPermission() {
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.ASSIGN_ROOM_STAFF)).thenReturn(false);

        assertThrows(ClinicAccessDeniedException.class, () -> service.assignStaff(userId, clinicId, roomId, staffId));
        assertThrows(ClinicAccessDeniedException.class, () -> service.unassignStaff(userId, clinicId, roomId, staffId));
    }

    @Test
    void assignStaffRejectsInactiveRoom() {
        allow(StaffPermission.ASSIGN_ROOM_STAFF);
        when(roomRepository.findByIdAndClinicId(roomId, clinicId)).thenReturn(Optional.of(room(false)));

        assertThrows(IllegalStateException.class, () -> service.assignStaff(userId, clinicId, roomId, staffId));

        verifyNoInteractions(clinicStaffRepository);
    }

    @Test
    void assignStaffRejectsUnknownStaff() {
        allow(StaffPermission.ASSIGN_ROOM_STAFF);
        when(roomRepository.findByIdAndClinicId(roomId, clinicId)).thenReturn(Optional.of(room(true)));
        when(clinicStaffRepository.findById(staffId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> service.assignStaff(userId, clinicId, roomId, staffId));
    }

    @Test
    void assignStaffRejectsStaffOfAnotherClinicOrInactiveStaff() {
        allow(StaffPermission.ASSIGN_ROOM_STAFF);
        when(roomRepository.findByIdAndClinicId(roomId, clinicId)).thenReturn(Optional.of(room(true)));
        ClinicStaff otherClinic = ClinicStaff.builder().id(staffId).clinicId(UUID.randomUUID())
                .role(StaffRole.DOCTOR).active(true).build();
        ClinicStaff inactive = ClinicStaff.builder().id(staffId).clinicId(clinicId)
                .role(StaffRole.DOCTOR).active(false).build();
        when(clinicStaffRepository.findById(staffId)).thenReturn(Optional.of(otherClinic)).thenReturn(Optional.of(inactive));

        assertThrows(IllegalArgumentException.class, () -> service.assignStaff(userId, clinicId, roomId, staffId));
        assertThrows(IllegalArgumentException.class, () -> service.assignStaff(userId, clinicId, roomId, staffId));

        verify(assignmentRepository, never()).save(any());
    }

    @Test
    void assignStaffOnlyAcceptsDoctors() {
        allow(StaffPermission.ASSIGN_ROOM_STAFF);
        when(roomRepository.findByIdAndClinicId(roomId, clinicId)).thenReturn(Optional.of(room(true)));
        when(clinicStaffRepository.findById(staffId)).thenReturn(Optional.of(
                ClinicStaff.builder().id(staffId).clinicId(clinicId).role(StaffRole.CLINIC_ADMIN).active(true).build()));

        assertThrows(IllegalArgumentException.class, () -> service.assignStaff(userId, clinicId, roomId, staffId));
    }

    @Test
    void assignStaffCreatesNewActiveAssignment() {
        allow(StaffPermission.ASSIGN_ROOM_STAFF);
        when(roomRepository.findByIdAndClinicId(roomId, clinicId)).thenReturn(Optional.of(room(true)));
        when(clinicStaffRepository.findById(staffId)).thenReturn(Optional.of(doctor()));
        when(assignmentRepository.findByClinicIdAndRoomIdAndStaffId(clinicId, roomId, staffId)).thenReturn(Optional.empty());
        when(assignmentRepository.save(any(ClinicRoomStaffAssignment.class))).thenAnswer(inv -> inv.getArgument(0));

        ClinicRoomStaffAssignment assignment = service.assignStaff(userId, clinicId, roomId, staffId);

        assertNotNull(assignment.getId());
        assertEquals(clinicId, assignment.getClinicId());
        assertEquals(roomId, assignment.getRoomId());
        assertEquals(staffId, assignment.getStaffId());
        assertTrue(assignment.isActive());
        assertNotNull(assignment.getAssignedAt());
    }

    @Test
    void assignStaffReactivatesPreviousInactiveAssignment() {
        allow(StaffPermission.ASSIGN_ROOM_STAFF);
        ClinicRoomStaffAssignment previous = ClinicRoomStaffAssignment.builder().id(UUID.randomUUID())
                .active(false).build();
        previous.deactivate();
        when(roomRepository.findByIdAndClinicId(roomId, clinicId)).thenReturn(Optional.of(room(true)));
        when(clinicStaffRepository.findById(staffId)).thenReturn(Optional.of(doctor()));
        when(assignmentRepository.findByClinicIdAndRoomIdAndStaffId(clinicId, roomId, staffId))
                .thenReturn(Optional.of(previous));
        when(assignmentRepository.save(previous)).thenReturn(previous);

        ClinicRoomStaffAssignment assignment = service.assignStaff(userId, clinicId, roomId, staffId);

        assertTrue(assignment.isActive());
        assertNull(assignment.getUnassignedAt());
    }

    @Test
    void assignStaffKeepsAlreadyActiveAssignment() {
        allow(StaffPermission.ASSIGN_ROOM_STAFF);
        ClinicRoomStaffAssignment active = ClinicRoomStaffAssignment.builder().id(UUID.randomUUID()).active(true).build();
        when(roomRepository.findByIdAndClinicId(roomId, clinicId)).thenReturn(Optional.of(room(true)));
        when(clinicStaffRepository.findById(staffId)).thenReturn(Optional.of(doctor()));
        when(assignmentRepository.findByClinicIdAndRoomIdAndStaffId(clinicId, roomId, staffId))
                .thenReturn(Optional.of(active));
        when(assignmentRepository.save(active)).thenReturn(active);

        assertTrue(service.assignStaff(userId, clinicId, roomId, staffId).isActive());
    }

    // ---------- unassignStaff ----------

    @Test
    void unassignStaffFailsWhenAssignmentDoesNotExist() {
        allow(StaffPermission.ASSIGN_ROOM_STAFF);
        when(roomRepository.findByIdAndClinicId(roomId, clinicId)).thenReturn(Optional.of(room(true)));
        when(assignmentRepository.findByClinicIdAndRoomIdAndStaffId(clinicId, roomId, staffId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> service.unassignStaff(userId, clinicId, roomId, staffId));
    }

    @Test
    void unassignStaffDeactivatesActiveAssignment() {
        allow(StaffPermission.ASSIGN_ROOM_STAFF);
        ClinicRoomStaffAssignment active = ClinicRoomStaffAssignment.builder().id(UUID.randomUUID()).active(true).build();
        when(roomRepository.findByIdAndClinicId(roomId, clinicId)).thenReturn(Optional.of(room(true)));
        when(assignmentRepository.findByClinicIdAndRoomIdAndStaffId(clinicId, roomId, staffId))
                .thenReturn(Optional.of(active));

        service.unassignStaff(userId, clinicId, roomId, staffId);

        assertFalse(active.isActive());
        assertNotNull(active.getUnassignedAt());
        verify(assignmentRepository).save(active);
    }

    @Test
    void unassignStaffIsIdempotentForInactiveAssignment() {
        allow(StaffPermission.ASSIGN_ROOM_STAFF);
        ClinicRoomStaffAssignment inactive = ClinicRoomStaffAssignment.builder().id(UUID.randomUUID()).active(false).build();
        when(roomRepository.findByIdAndClinicId(roomId, clinicId)).thenReturn(Optional.of(room(true)));
        when(assignmentRepository.findByClinicIdAndRoomIdAndStaffId(clinicId, roomId, staffId))
                .thenReturn(Optional.of(inactive));

        service.unassignStaff(userId, clinicId, roomId, staffId);

        verify(assignmentRepository, never()).save(any());
    }
}
