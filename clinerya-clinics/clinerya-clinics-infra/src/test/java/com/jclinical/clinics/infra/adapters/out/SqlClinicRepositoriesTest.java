package com.jclinical.clinics.infra.adapters.out;

import com.jclinical.clinics.domain.model.Clinic;
import com.jclinical.clinics.domain.model.ClinicRoom;
import com.jclinical.clinics.domain.model.ClinicRoomStaffAssignment;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SqlClinicRepositoriesTest {

    @Mock SpringDataClinicRepository clinics;
    @Mock ClinicMapper clinicMapper;
    @InjectMocks SqlClinicRepository clinicRepository;

    @Mock SpringDataClinicRoomRepository rooms;
    @Mock ClinicRoomMapper roomMapper;
    @InjectMocks SqlClinicRoomRepository roomRepository;

    @Mock SpringDataClinicRoomStaffAssignmentRepository assignments;
    @Mock ClinicRoomStaffAssignmentMapper assignmentMapper;
    @InjectMocks SqlClinicRoomStaffAssignmentRepository assignmentRepository;

    @Test
    void savesAndLooksUpClinicsByIdAndOwner() {
        UUID clinicId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        Clinic domain = org.mockito.Mockito.mock(Clinic.class);
        ClinicEntity entity = new ClinicEntity();
        when(clinicMapper.toEntity(domain)).thenReturn(entity);
        when(clinics.save(entity)).thenReturn(entity);
        when(clinicMapper.toDomain(entity)).thenReturn(domain);
        assertSame(domain, clinicRepository.save(domain));
        when(clinics.findById(clinicId)).thenReturn(Optional.of(entity));
        when(clinics.findByOwnerUserId(ownerId)).thenReturn(List.of(entity));
        assertEquals(Optional.of(domain), clinicRepository.findById(clinicId));
        assertEquals(List.of(domain), clinicRepository.findByOwnerUserId(ownerId));
    }

    @Test
    void savesAndSearchesClinicRoomsAndDelegatesNameCheck() {
        UUID clinicId = UUID.randomUUID();
        UUID roomId = UUID.randomUUID();
        ClinicRoom domain = org.mockito.Mockito.mock(ClinicRoom.class);
        ClinicRoomEntity entity = new ClinicRoomEntity();
        when(roomMapper.toEntity(domain)).thenReturn(entity);
        when(rooms.save(entity)).thenReturn(entity);
        when(roomMapper.toDomain(entity)).thenReturn(domain);
        assertSame(domain, roomRepository.save(domain));
        when(rooms.findByIdAndClinicId(roomId, clinicId)).thenReturn(Optional.of(entity));
        when(rooms.findByClinicIdOrderByNameAsc(clinicId)).thenReturn(List.of(entity));
        when(rooms.findByClinicIdAndActiveTrueOrderByNameAsc(clinicId)).thenReturn(List.of(entity));
        when(rooms.existsByNameAndClinicId("Room 1", clinicId, roomId)).thenReturn(true);
        assertEquals(Optional.of(domain), roomRepository.findByIdAndClinicId(roomId, clinicId));
        assertEquals(List.of(domain), roomRepository.findByClinicId(clinicId));
        assertEquals(List.of(domain), roomRepository.findActiveByClinicId(clinicId));
        assertEquals(true, roomRepository.existsByNameAndClinicId("Room 1", clinicId, roomId));
    }

    @Test
    void persistsAssignmentsAndReturnsOnlyTheActiveRoomAssignmentsQuery() {
        UUID clinicId = UUID.randomUUID();
        UUID roomId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();
        ClinicRoomStaffAssignment domain = org.mockito.Mockito.mock(ClinicRoomStaffAssignment.class);
        ClinicRoomStaffAssignmentEntity entity = new ClinicRoomStaffAssignmentEntity();
        when(assignmentMapper.toEntity(domain)).thenReturn(entity);
        when(assignments.save(entity)).thenReturn(entity);
        when(assignmentMapper.toDomain(entity)).thenReturn(domain);
        assertSame(domain, assignmentRepository.save(domain));
        when(assignments.findByClinicIdAndRoomIdAndStaffId(clinicId, roomId, staffId)).thenReturn(Optional.of(entity));
        when(assignments.findByClinicIdAndRoomIdAndActiveTrueOrderByAssignedAtAsc(clinicId, roomId)).thenReturn(List.of(entity));
        assertEquals(Optional.of(domain), assignmentRepository.findByClinicIdAndRoomIdAndStaffId(clinicId, roomId, staffId));
        assertEquals(List.of(domain), assignmentRepository.findByClinicIdAndRoomId(clinicId, roomId));
    }
}
