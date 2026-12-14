package com.jclinical.clinics.infra.config;

import com.jclinical.clinics.domain.model.Clinic;
import com.jclinical.clinics.domain.model.ClinicRoom;
import com.jclinical.clinics.domain.model.ClinicRoomStaffAssignment;
import com.jclinical.clinics.domain.ports.in.GetClinicSettingsUseCase;
import com.jclinical.clinics.domain.ports.in.ManageClinicUseCase;
import com.jclinical.clinics.domain.ports.out.ClinicRepositoryPort;
import com.jclinical.clinics.domain.ports.out.ClinicRoomRepositoryPort;
import com.jclinical.clinics.domain.ports.out.ClinicRoomStaffAssignmentRepositoryPort;
import com.jclinical.clinics.infra.adapters.out.ClinicEntity;
import com.jclinical.clinics.infra.adapters.out.ClinicRoomEntity;
import com.jclinical.clinics.infra.adapters.out.ClinicRoomStaffAssignmentEntity;
import com.jclinical.core.security.StaffPermissionCheckerPort;
import com.jclinical.staff.domain.ports.out.ClinicStaffRepositoryPort;
import com.jclinical.staff.domain.ports.out.DoctorProfileRepositoryPort;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;

class ClinicDomainConfigTest {

    private final ClinicDomainConfig config = new ClinicDomainConfig();
    private final LocalDateTime now = LocalDateTime.of(2026, 3, 4, 12, 0);

    @Test
    void createsClinicServicesAndReusesManageServiceForSettings() {
        var clinicRepo = mock(ClinicRepositoryPort.class);
        var staffRepo = mock(ClinicStaffRepositoryPort.class);
        var doctorRepo = mock(DoctorProfileRepositoryPort.class);
        var roomRepo = mock(ClinicRoomRepositoryPort.class);
        var assignments = mock(ClinicRoomStaffAssignmentRepositoryPort.class);
        var permission = mock(StaffPermissionCheckerPort.class);
        var onboard = config.onboardClinicUseCase(clinicRepo, staffRepo, doctorRepo);
        var manage = config.manageClinicUseCase(clinicRepo, staffRepo, doctorRepo, permission,
                mock(com.jclinical.staff.domain.ports.in.ManageClinicStaffUseCase.class));

        assertNotNull(onboard);
        assertSame(manage, config.getClinicSettingsUseCase(manage));
        assertNotNull(config.manageClinicRoomsUseCase(roomRepo, assignments, staffRepo, permission,
                org.mockito.Mockito.mock(com.jclinical.core.plan.ClinicPlanEntitlementPort.class)));
    }

    @Test
    void mapsClinicEntityAndResponseAndHandlesNullValues() {
        var mapper = config.clinicMapper();
        assertNull(mapper.toEntity(null));
        assertNull(mapper.toDomain(null));
        assertNull(mapper.toResponse(null));
        var clinic = Clinic.builder().id(UUID.randomUUID()).organizationId(UUID.randomUUID())
                .ownerUserId(UUID.randomUUID()).name("Clínica Norte").legalName("Clínica Norte SA")
                .rfc("ABC010101AAA").taxRegimeCode("601").addressStreet("Reforma 1")
                .email("clinica@example.test").timezone("America/Mexico_City").active(true)
                .materialReservationLeadDays(5).createdAt(now).updatedAt(now).build();

        ClinicEntity entity = mapper.toEntity(clinic);

        assertEquals(clinic.getEmail(), entity.getEmail());
        assertEquals(clinic.getMaterialReservationLeadDays(), mapper.toDomain(entity).getMaterialReservationLeadDays());
        assertEquals(clinic.getId(), mapper.toResponse(clinic).id());
    }

    @Test
    void mapsRoomsToEntityDomainAndResponse() {
        var mapper = config.clinicRoomMapper();
        assertNull(mapper.toEntity(null));
        assertNull(mapper.toDomain(null));
        assertNull(mapper.toResponse(null));
        var room = ClinicRoom.builder().id(UUID.randomUUID()).clinicId(UUID.randomUUID()).name("Consultorio 1")
                .code("C1").colorHex("#AABBCC").description("Principal").active(false).createdAt(now).updatedAt(now).build();

        ClinicRoomEntity entity = mapper.toEntity(room);

        assertEquals("C1", entity.getCode());
        assertEquals(room.getId(), mapper.toDomain(entity).getId());
        assertEquals("Consultorio 1", mapper.toResponse(room).name());
    }

    @Test
    void mapsRoomAssignmentsAndHandlesNull() {
        var mapper = config.clinicRoomStaffAssignmentMapper();
        assertNull(mapper.toEntity(null));
        assertNull(mapper.toDomain(null));
        var assignment = ClinicRoomStaffAssignment.builder().id(UUID.randomUUID()).clinicId(UUID.randomUUID())
                .roomId(UUID.randomUUID()).staffId(UUID.randomUUID()).active(false).assignedAt(now)
                .unassignedAt(now).createdAt(now).updatedAt(now).build();

        ClinicRoomStaffAssignmentEntity entity = mapper.toEntity(assignment);

        assertEquals(assignment.getStaffId(), entity.getStaffId());
        assertEquals(assignment.isActive(), mapper.toDomain(entity).isActive());
        assertEquals(now, mapper.toDomain(entity).getUnassignedAt());
    }
}
