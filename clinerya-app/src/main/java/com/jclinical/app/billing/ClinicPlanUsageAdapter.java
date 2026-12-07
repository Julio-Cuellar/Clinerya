package com.jclinical.app.billing;

import com.jclinical.attachments.SpringDataAttachmentRepository;
import com.jclinical.clinics.domain.ports.out.ClinicRoomRepositoryPort;
import com.jclinical.core.plan.ClinicOwnerPort;
import com.jclinical.core.plan.PlanUsagePort;
import com.jclinical.staff.domain.model.ClinicStaff;
import com.jclinical.staff.domain.ports.out.ClinicStaffRepositoryPort;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Consumo actual de una clinica frente a los limites de su plan. Se calcula con los mismos
 * criterios que las validaciones de alta (el titular no ocupa lugar, solo cuentan activos).
 */
@Component
@RequiredArgsConstructor
public class ClinicPlanUsageAdapter implements PlanUsagePort {

    private final ClinicStaffRepositoryPort staffRepository;
    private final ClinicOwnerPort ownerPort;
    private final ClinicRoomRepositoryPort roomRepository;
    private final SpringDataAttachmentRepository attachmentRepository;

    @Override
    public PlanUsage usageOf(UUID clinicId) {
        Optional<UUID> owner = ownerPort.findOwnerUserId(clinicId);
        long collaborators = staffRepository.findByClinicId(clinicId).stream()
                .filter(ClinicStaff::isActive)
                .filter(staff -> owner.isEmpty() || !owner.get().equals(staff.getUserId()))
                .count();
        long rooms = roomRepository.findActiveByClinicId(clinicId).size();
        long storage = attachmentRepository.sumSizeBytesByClinicId(clinicId);
        return new PlanUsage(collaborators, rooms, storage);
    }
}
