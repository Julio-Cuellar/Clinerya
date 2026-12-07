package com.jclinical.app.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.jclinical.attachments.SpringDataAttachmentRepository;
import com.jclinical.clinics.domain.model.ClinicRoom;
import com.jclinical.clinics.domain.ports.out.ClinicRoomRepositoryPort;
import com.jclinical.core.plan.ClinicOwnerPort;
import com.jclinical.core.plan.PlanUsagePort.PlanUsage;
import com.jclinical.staff.domain.model.ClinicStaff;
import com.jclinical.staff.domain.ports.out.ClinicStaffRepositoryPort;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ClinicPlanUsageAdapterTest {

    private final UUID clinicId = UUID.randomUUID();
    private final UUID ownerId = UUID.randomUUID();
    private final ClinicStaffRepositoryPort staff = mock(ClinicStaffRepositoryPort.class);
    private final ClinicOwnerPort owners = mock(ClinicOwnerPort.class);
    private final ClinicRoomRepositoryPort rooms = mock(ClinicRoomRepositoryPort.class);
    private final SpringDataAttachmentRepository attachments = mock(SpringDataAttachmentRepository.class);
    private final ClinicPlanUsageAdapter adapter = new ClinicPlanUsageAdapter(staff, owners, rooms, attachments);

    private ClinicStaff member(UUID userId, boolean active) {
        return ClinicStaff.builder().id(UUID.randomUUID()).clinicId(clinicId).userId(userId).active(active).build();
    }

    @Test
    void countsActiveCollaboratorsWithoutTheOwnerPlusRoomsAndStorage() {
        when(owners.findOwnerUserId(clinicId)).thenReturn(Optional.of(ownerId));
        when(staff.findByClinicId(clinicId)).thenReturn(List.of(
                member(ownerId, true),
                member(UUID.randomUUID(), true),
                member(UUID.randomUUID(), true),
                member(UUID.randomUUID(), false)));
        when(rooms.findActiveByClinicId(clinicId)).thenReturn(List.of(mock(ClinicRoom.class)));
        when(attachments.sumSizeBytesByClinicId(clinicId)).thenReturn(1234L);

        PlanUsage usage = adapter.usageOf(clinicId);

        assertEquals(2, usage.collaborators());
        assertEquals(1, usage.activeRooms());
        assertEquals(1234L, usage.storageBytes());
    }

    @Test
    void countsEveryActiveMemberWhenTheOwnerIsUnknown() {
        when(owners.findOwnerUserId(clinicId)).thenReturn(Optional.empty());
        when(staff.findByClinicId(clinicId)).thenReturn(List.of(member(ownerId, true), member(UUID.randomUUID(), true)));
        when(rooms.findActiveByClinicId(clinicId)).thenReturn(List.of());

        assertEquals(2, adapter.usageOf(clinicId).collaborators());
    }
}
