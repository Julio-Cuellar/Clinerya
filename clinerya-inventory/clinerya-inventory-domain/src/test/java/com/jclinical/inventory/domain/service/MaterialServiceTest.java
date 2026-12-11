package com.jclinical.inventory.domain.service;

import com.jclinical.core.security.StaffPermission;
import com.jclinical.core.security.StaffPermissionCheckerPort;
import com.jclinical.inventory.domain.model.Material;
import com.jclinical.inventory.domain.ports.in.ManageMaterialUseCase.CreateMaterialCommand;
import com.jclinical.inventory.domain.ports.in.ManageMaterialUseCase.UpdateMaterialCommand;
import com.jclinical.inventory.domain.ports.out.MaterialRepositoryPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MaterialServiceTest {

    private final MaterialRepositoryPort repository = mock(MaterialRepositoryPort.class);
    private final StaffPermissionCheckerPort permissions = mock(StaffPermissionCheckerPort.class);
    private final UUID clinicId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final UUID materialId = UUID.randomUUID();
    private final MaterialService service = new MaterialService(repository, permissions);

    @BeforeEach
    void allowManagingMaterials() {
        when(permissions.hasPermission(clinicId, userId, StaffPermission.MANAGE_MATERIALS)).thenReturn(true);
        when(repository.save(any(Material.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void rejectsCreateWhenInternalCodeAlreadyExistsIgnoringCaseAndOuterSpaces() {
        when(repository.existsByClinicIdAndInternalCodeExcludingMaterialId(clinicId, "ABC-123", null))
                .thenReturn(true);

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> service.createMaterial(userId, clinicId, createCommand("  ABC-123  ")));

        assertEquals("Ya existe un material con el mismo código interno en esta clínica.", exception.getMessage());
        verify(repository, never()).save(any(Material.class));
    }

    @Test
    void rejectsUpdateWhenAnotherMaterialInTheClinicHasTheInternalCode() {
        Material current = existingMaterial("OLD-CODE");
        when(repository.findByIdAndClinicId(materialId, clinicId)).thenReturn(Optional.of(current));
        when(repository.existsByClinicIdAndInternalCodeExcludingMaterialId(clinicId, "NEW-CODE", materialId))
                .thenReturn(true);

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> service.updateMaterial(userId, materialId, clinicId, updateCommand("  new-code ")));

        assertEquals("Ya existe un material con el mismo código interno en esta clínica.", exception.getMessage());
        verify(repository, never()).save(any(Material.class));
    }

    @Test
    void permitsUpdatingMaterialWithoutTreatingItsOwnCodeAsDuplicate() {
        Material current = existingMaterial("SAME-CODE");
        when(repository.findByIdAndClinicId(materialId, clinicId)).thenReturn(Optional.of(current));
        when(repository.existsByClinicIdAndInternalCodeExcludingMaterialId(clinicId, "SAME-CODE", materialId))
                .thenReturn(false);

        Material updated = service.updateMaterial(userId, materialId, clinicId, updateCommand(" SAME-CODE "));

        assertEquals("SAME-CODE", updated.getInternalCode());
        verify(repository).existsByClinicIdAndInternalCodeExcludingMaterialId(clinicId, "SAME-CODE", materialId);
    }

    @Test
    void skipsDuplicateLookupForBlankInternalCode() {
        Material created = service.createMaterial(userId, clinicId, createCommand("   "));

        assertNotNull(created);
        verify(repository, never()).existsByClinicIdAndInternalCodeExcludingMaterialId(any(), any(), any());
    }

    private CreateMaterialCommand createCommand(String internalCode) {
        return new CreateMaterialCommand("Material", null, internalCode, null, null, "pieza", null,
                BigDecimal.ONE, BigDecimal.TEN, BigDecimal.ZERO, false, null, false);
    }

    private UpdateMaterialCommand updateCommand(String internalCode) {
        return new UpdateMaterialCommand("Material", null, internalCode, null, null, "pieza", null,
                BigDecimal.ONE, BigDecimal.TEN, BigDecimal.ZERO, false, null, false, true);
    }

    private Material existingMaterial(String internalCode) {
        return Material.builder().id(materialId).clinicId(clinicId).name("Material").internalCode(internalCode)
                .unitOfMeasure("pieza").quantityPerPresentation(BigDecimal.ONE).unitCost(BigDecimal.TEN)
                .currentStock(BigDecimal.ZERO).minimumStock(BigDecimal.ZERO).active(true).build();
    }
}
